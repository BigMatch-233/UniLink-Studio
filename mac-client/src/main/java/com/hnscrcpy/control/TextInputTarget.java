package com.hnscrcpy.control;

/**
 * 文本与剪贴板注入抽象（鸿蒙走 uitest inputText，安卓走 scrcpy 原生文本/剪贴板粘贴通道）。
 */
public interface TextInputTarget extends AutoCloseable {

    void setAnchor(int x, int y);

    void append(String text);

    void injectNow(String text);

    void flushSync();

    @Override
    void close();
}
