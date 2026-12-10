package com.hnscrcpy.stream;

import com.hnscrcpy.session.SessionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.Socket;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Timer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * hosScrcpy jar 的反射桥。jar 无再分发授权、且自带 grpc/netty/protobuf
 * （与外部依赖冲突，见 docs/HOS_SCRCPY_PROTOCOL.md），因此：
 * - 编译期零依赖，运行期通过 URLClassLoader 加载；
 * - 父加载器为系统类加载器（本应用不含 grpc/netty/protobuf，委托落空后由 jar 自带实现加载）；
 * - ScreenCapCallback 接口用动态代理实现。
 *
 * @Author: taxiao
 * WeChat：他晓
 * CSDN:http://blog.csdn.net/yin13753884368/article
 * Github:https://github.com/taxiao213
 */

public final class HosScrcpyBridge implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(HosScrcpyBridge.class);
    private static final String PKG = "com.huawei.hosscrcpy.api.";
    /**
     * 按规范化 jar 路径复用 URLClassLoader：避免关窗时立即 loader.close() 导致后台正在异步收尾的
     * Netty grpc-nio-worker-ELG 线程延迟加载 DefaultPromise$1 报 NoClassDefFoundError。
     */
    private static final ConcurrentHashMap<Path, URLClassLoader> SHARED_LOADERS = new ConcurrentHashMap<>();

    private final URLClassLoader loader;
    private final Object device;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private HosScrcpyBridge(URLClassLoader loader, Object device) {
        this.loader = loader;
        this.device = device;
    }

    /** 打开设备桥：构造 HosRemoteConfig + HosRemoteDevice（会触发设备检查）。 */
    public static HosScrcpyBridge open(Path jar, String sn, String hdcPath, VideoConfig cfg) {
        try {
            Path normalizedJar = jar.toAbsolutePath().normalize();
            URLClassLoader loader = SHARED_LOADERS.computeIfAbsent(normalizedJar, p -> {
                try {
                    return new URLClassLoader(
                            new URL[]{p.toUri().toURL()}, ClassLoader.getSystemClassLoader());
                } catch (java.io.IOException e) {
                    throw new SessionException("加载 hosScrcpy jar 失败: " + p, e);
                }
            });
            Class<?> configClass = loader.loadClass(PKG + "HosRemoteConfig");
            Object config = configClass.getConstructor(String.class).newInstance(sn);
            configClass.getMethod("setHdcPath", String.class).invoke(config, hdcPath);
            configClass.getMethod("setFrameRate", int.class).invoke(config, cfg.fps());
            configClass.getMethod("setBitRate", int.class).invoke(config, cfg.bitRateMbps());
            configClass.getMethod("setIFrameInterval", int.class).invoke(config, cfg.iFrameIntervalMs());
            configClass.getMethod("setScale", int.class).invoke(config, cfg.scale());
            Class<?> deviceClass = loader.loadClass(PKG + "HosRemoteDevice");
            Object device = deviceClass.getConstructor(configClass).newInstance(config);
            log.info("hosScrcpy bridge opened for {} (fps={}, bitrate={}Mbps)", sn, cfg.fps(), cfg.bitRateMbps());
            return new HosScrcpyBridge(loader, device);
        } catch (ReflectiveOperationException e) {
            throw new SessionException("初始化 hosScrcpy 桥失败: " + e, e);
        }
    }

    /** 创建 ScreenCapCallback 动态代理。 */
    public Object newCallback(FrameSink sink) {
        try {
            Class<?> cbClass = loader.loadClass(PKG + "ScreenCapCallback");
            InvocationHandler handler = (proxy, method, args) -> dispatch(method, args, sink);
            return Proxy.newProxyInstance(loader, new Class<?>[]{cbClass}, handler);
        } catch (ClassNotFoundException e) {
            throw new SessionException("hosScrcpy jar 缺少 ScreenCapCallback 接口", e);
        }
    }

    private static Object dispatch(Method method, Object[] args, FrameSink sink) {
        switch (method.getName()) {
            case "onReady" -> sink.onStreamReady();
            case "onData" -> {
                ByteBuffer bb = (ByteBuffer) args[0];
                byte[] data = new byte[bb.remaining()];
                bb.duplicate().get(data);
                sink.onH264Frame(data);
            }
            case "onException" -> sink.onStreamError((Throwable) args[0]);
            default -> {
                // Object 方法（toString/hashCode/equals）不转发
            }
        }
        return null;
    }

    /** 反射调用 device 的无参/有参方法。 */
    public Object invoke(String name, Class<?>[] signature, Object... args) {
        try {
            Method m = device.getClass().getMethod(name, signature);
            return m.invoke(device, args);
        } catch (ReflectiveOperationException e) {
            throw new SessionException("调用 hosScrcpy 方法失败: " + name, e);
        }
    }

    public void startCaptureScreen(Object callback) {
        invoke("startCaptureScreen", new Class<?>[]{callback.getClass().getInterfaces()[0]}, callback);
    }

    public void stopCaptureScreen() {
        invoke("stopCaptureScreen", new Class<?>[0]);
    }

    public void requestIDRFrame() {
        invoke("requestIDRFrame", new Class<?>[0]);
    }

    /**
     * 桥内 shell：经设备侧投屏守护进程的既有连接执行命令，免去每次本地起 hdc
     * 子进程的开销（实测 ~130ms vs ~270ms；文本注入省得更多）。1.0.20-beta 起可用。
     * 设备侧异常经 invoke 包装为 SessionException 抛出。
     */
    public String executeShellCommand(String command, int timeoutSec) {
        Object out = invoke("executeShellCommand",
                new Class<?>[]{String.class, int.class}, command, timeoutSec);
        return out == null ? "" : out.toString();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        releaseDeviceResources(device, 0);
    }

    /**
     * hosScrcpy 1.0.20-beta 的 HosRemoteDevice 在构造期会创建多个非守护线程池
     * (Executors.newFixedThreadPool / newSingleThreadExecutor) 与非守护 java.util.Timer，
     * 且 stopCaptureScreen() 不会关闭全部线程池与 Timer，导致窗口关闭后 JVM 无法退出
     * （macOS 程序坞出现「应用程序无响应」）以及每会话约 90MB 缓冲无法被 GC 回收。
     * 此处通过反射统一中断并清理所有底层线程池、Timer 与残留 Socket。
     */
    private static void releaseDeviceResources(Object target, int depth) {
        if (target == null || depth > 2) {
            return;
        }
        for (Field f : target.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            try {
                f.setAccessible(true);
                Object val = f.get(target);
                if (val == null) {
                    continue;
                }
                if (val instanceof ExecutorService es) {
                    es.shutdownNow();
                } else if (val instanceof Timer timer) {
                    timer.cancel();
                } else if (val instanceof Socket sock) {
                    try {
                        sock.close();
                    } catch (java.io.IOException ignored) {
                    }
                } else if (depth == 0 && val.getClass().getName().startsWith("com.huawei.hosscrcpy.")) {
                    releaseDeviceResources(val, depth + 1);
                }
            } catch (Exception e) {
                log.debug("release field {} failed: {}", f.getName(), e.toString());
            }
        }
    }
}
