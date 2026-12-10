package com.hnscrcpy.util;

import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 纯 Java 零依赖 ISO/IEC 18004 二维码生成器（Byte 模式，ECC Level M，支持 Version 1–10，最高 213 字节）。
 * 专用于生成 Android 11+ 无线调试标准配对二维码（{@code WIFI:T:ADB;S:<name>;P:<pass>;;}）。
 */
public final class QrCodeGenerator {

    // ECC Level M 参数表（Version 1..10）：[totalCodewords, ecCodewordsPerBlock, numBlocksGroup1, dataPerBlockG1, numBlocksG2, dataPerBlockG2]
    private static final int[][] VERSION_M = {
            null,
            {26, 10, 1, 16, 0, 0},     // V1 (21x21)
            {44, 16, 1, 28, 0, 0},     // V2 (25x25)
            {70, 26, 1, 44, 0, 0},     // V3 (29x29)
            {100, 18, 2, 32, 0, 0},    // V4 (33x33)
            {134, 24, 2, 43, 0, 0},    // V5 (37x37)
            {172, 16, 4, 27, 0, 0},    // V6 (41x41)
            {196, 18, 4, 31, 0, 0},    // V7 (45x45)
            {242, 22, 2, 38, 2, 39},   // V8 (49x49)
            {292, 22, 3, 36, 2, 37},   // V9 (53x53)
            {346, 26, 4, 43, 1, 44}    // V10 (57x57)
    };

    private static final int[][] ALIGNMENT_POS = {
            null,
            {},
            {6, 18},
            {6, 22},
            {6, 26},
            {6, 30},
            {6, 34},
            {6, 22, 38},
            {6, 24, 42},
            {6, 26, 46},
            {6, 28, 50}
    };

    private QrCodeGenerator() {
    }

    /** 生成标准 Android 11+ 无线调试扫码配对内容。 */
    public static String androidPairingPayload(String serviceName, String password) {
        return "WIFI:T:ADB;S:" + serviceName + ";P:" + password + ";;";
    }

    /** 将字符串编码为二维码布尔矩阵（true=黑点，false=白点）。 */
    public static boolean[][] encode(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int version = chooseVersion(data.length);
        int[] spec = VERSION_M[version];
        int totalDataCodewords = spec[2] * spec[3] + spec[4] * spec[5];

        byte[] dataBytes = buildDataCodewords(data, version, totalDataCodewords);
        byte[] allCodewords = interleaveWithEc(dataBytes, spec);

        int size = version * 4 + 17;
        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunction = new boolean[size][size];

        drawFunctionPatterns(modules, isFunction, version);
        drawCodewords(modules, isFunction, allCodewords);

        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] candidate = copyMatrix(modules);
            applyMask(candidate, isFunction, mask);
            drawFormatBits(candidate, mask);
            int penalty = penaltyScore(candidate);
            if (penalty < bestPenalty) {
                bestPenalty = penalty;
                bestMask = mask;
            }
        }

        applyMask(modules, isFunction, bestMask);
        drawFormatBits(modules, bestMask);
        return modules;
    }

    /** 渲染为清晰锐利的 JavaFX Image（带 4 格标准白边 Quiet Zone）。 */
    public static WritableImage renderToImage(String text, int scalePx) {
        boolean[][] matrix = encode(text);
        int quiet = 4;
        int n = matrix.length;
        int totalModules = n + quiet * 2;
        int imgSize = totalModules * Math.max(2, scalePx);
        WritableImage img = new WritableImage(imgSize, imgSize);
        PixelWriter pw = img.getPixelWriter();
        Color dark = Color.web("#111827");
        Color light = Color.WHITE;

        for (int py = 0; py < imgSize; py++) {
            int my = py / scalePx - quiet;
            for (int px = 0; px < imgSize; px++) {
                int mx = px / scalePx - quiet;
                boolean black = mx >= 0 && mx < n && my >= 0 && my < n && matrix[my][mx];
                pw.setColor(px, py, black ? dark : light);
            }
        }
        return img;
    }

    private static int chooseVersion(int byteLen) {
        for (int v = 1; v < VERSION_M.length; v++) {
            int[] spec = VERSION_M[v];
            int totalData = spec[2] * spec[3] + spec[4] * spec[5];
            int headerBits = 4 + (v <= 9 ? 8 : 16);
            int neededBytes = (headerBits + byteLen * 8 + 7) / 8;
            if (neededBytes <= totalData) {
                return v;
            }
        }
        throw new IllegalArgumentException("QR payload too long: " + byteLen + " bytes");
    }

    private static byte[] buildDataCodewords(byte[] data, int version, int totalDataCodewords) {
        BitBuffer bb = new BitBuffer();
        bb.appendBits(0b0100, 4); // Byte mode
        bb.appendBits(data.length, version <= 9 ? 8 : 16);
        for (byte b : data) {
            bb.appendBits(b & 0xFF, 8);
        }
        int capacityBits = totalDataCodewords * 8;
        int terminator = Math.min(4, capacityBits - bb.bitLength());
        bb.appendBits(0, terminator);
        int padBits = (8 - (bb.bitLength() % 8)) % 8;
        bb.appendBits(0, padBits);

        int padByteToggle = 0;
        while (bb.bitLength() < capacityBits) {
            bb.appendBits(padByteToggle == 0 ? 0xEC : 0x11, 8);
            padByteToggle ^= 1;
        }
        return bb.toByteArray();
    }

    private static byte[] interleaveWithEc(byte[] dataBytes, int[] spec) {
        int ecLen = spec[1];
        int g1Blocks = spec[2];
        int g1DataLen = spec[3];
        int g2Blocks = spec[4];
        int g2DataLen = spec[5];
        int numBlocks = g1Blocks + g2Blocks;

        byte[][] dataBlocks = new byte[numBlocks][];
        byte[][] ecBlocks = new byte[numBlocks][];
        int[] divisor = reedSolomonComputeDivisor(ecLen);

        int offset = 0;
        for (int i = 0; i < numBlocks; i++) {
            int len = i < g1Blocks ? g1DataLen : g2DataLen;
            dataBlocks[i] = Arrays.copyOfRange(dataBytes, offset, offset + len);
            ecBlocks[i] = reedSolomonComputeRemainder(dataBlocks[i], divisor);
            offset += len;
        }

        byte[] out = new byte[spec[0]];
        int idx = 0;
        int maxDataLen = Math.max(g1DataLen, g2DataLen);
        for (int col = 0; col < maxDataLen; col++) {
            for (int b = 0; b < numBlocks; b++) {
                if (col < dataBlocks[b].length) {
                    out[idx++] = dataBlocks[b][col];
                }
            }
        }
        for (int col = 0; col < ecLen; col++) {
            for (int b = 0; b < numBlocks; b++) {
                out[idx++] = ecBlocks[b][col];
            }
        }
        return out;
    }

    private static int[] reedSolomonComputeDivisor(int degree) {
        int[] result = new int[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = gfMultiply(result[j], root);
                if (j + 1 < degree) {
                    result[j] ^= result[j + 1];
                }
            }
            root = gfMultiply(root, 0x02);
        }
        return result;
    }

    private static byte[] reedSolomonComputeRemainder(byte[] data, int[] divisor) {
        int[] result = new int[divisor.length];
        for (byte b : data) {
            int factor = (b & 0xFF) ^ result[0];
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int i = 0; i < divisor.length; i++) {
                result[i] ^= gfMultiply(divisor[i], factor);
            }
        }
        byte[] out = new byte[result.length];
        for (int i = 0; i < result.length; i++) {
            out[i] = (byte) result[i];
        }
        return out;
    }

    private static int gfMultiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static void drawFunctionPatterns(boolean[][] m, boolean[][] f, int version) {
        int size = m.length;
        // Timing patterns
        for (int i = 0; i < size; i++) {
            setFunc(m, f, 6, i, i % 2 == 0);
            setFunc(m, f, i, 6, i % 2 == 0);
        }
        // Finder patterns + separators
        drawFinder(m, f, 3, 3);
        drawFinder(m, f, size - 4, 3);
        drawFinder(m, f, 3, size - 4);

        // Alignment patterns
        int[] pos = ALIGNMENT_POS[version];
        for (int i = 0; i < pos.length; i++) {
            for (int j = 0; j < pos.length; j++) {
                boolean onFinder = (i == 0 && j == 0)
                        || (i == 0 && j == pos.length - 1)
                        || (i == pos.length - 1 && j == 0);
                if (!onFinder) {
                    drawAlignment(m, f, pos[j], pos[i]);
                }
            }
        }
        // Reserve format info areas
        for (int i = 0; i <= 8; i++) {
            if (i != 6) {
                setFunc(m, f, 8, i, false);
                setFunc(m, f, i, 8, false);
            }
        }
        for (int i = 0; i < 8; i++) {
            setFunc(m, f, size - 1 - i, 8, false);
        }
        for (int i = 0; i < 7; i++) {
            setFunc(m, f, 8, size - 1 - i, false);
        }
        // Dark module
        setFunc(m, f, 8, size - 8, true);

        // Version info (V7+)
        if (version >= 7) {
            int rem = version;
            for (int i = 0; i < 12; i++) {
                rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
            }
            int bits = (version << 12) | rem;
            for (int i = 0; i < 18; i++) {
                boolean bit = ((bits >>> i) & 1) != 0;
                int a = size - 11 + (i % 3);
                int b = i / 3;
                setFunc(m, f, a, b, bit);
                setFunc(m, f, b, a, bit);
            }
        }
    }

    private static void drawFinder(boolean[][] m, boolean[][] f, int cx, int cy) {
        int size = m.length;
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx;
                int y = cy + dy;
                if (x >= 0 && x < size && y >= 0 && y < size) {
                    int dist = Math.max(Math.abs(dx), Math.abs(dy));
                    setFunc(m, f, x, y, dist != 2 && dist != 4);
                }
            }
        }
    }

    private static void drawAlignment(boolean[][] m, boolean[][] f, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunc(m, f, cx + dx, cy + dy, dist != 1);
            }
        }
    }

    private static void setFunc(boolean[][] m, boolean[][] f, int x, int y, boolean dark) {
        m[y][x] = dark;
        f[y][x] = true;
    }

    private static void drawCodewords(boolean[][] m, boolean[][] f, byte[] data) {
        int size = m.length;
        int bitIdx = 0;
        int totalBits = data.length * 8;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!f[y][x] && bitIdx < totalBits) {
                        boolean bit = (((data[bitIdx >>> 3] & 0xFF) >>> (7 - (bitIdx & 7))) & 1) != 0;
                        m[y][x] = bit;
                        bitIdx++;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] m, boolean[][] f, int mask) {
        int size = m.length;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (f[y][x]) {
                    continue;
                }
                boolean invert = switch (mask) {
                    case 0 -> (x + y) % 2 == 0;
                    case 1 -> y % 2 == 0;
                    case 2 -> x % 3 == 0;
                    case 3 -> (x + y) % 3 == 0;
                    case 4 -> (x / 3 + y / 2) % 2 == 0;
                    case 5 -> (x * y) % 2 + (x * y) % 3 == 0;
                    case 6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0;
                    case 7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0;
                    default -> false;
                };
                if (invert) {
                    m[y][x] = !m[y][x];
                }
            }
        }
    }

    private static void drawFormatBits(boolean[][] m, int mask) {
        // ECC Level M format indicator = 00
        int data = (0b00 << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;
        int size = m.length;

        for (int i = 0; i <= 5; i++) m[i][8] = getBit(bits, i);
        m[7][8] = getBit(bits, 6);
        m[8][8] = getBit(bits, 7);
        m[8][7] = getBit(bits, 8);
        for (int i = 9; i < 15; i++) m[8][14 - i] = getBit(bits, i);

        for (int i = 0; i < 8; i++) m[8][size - 1 - i] = getBit(bits, i);
        for (int i = 8; i < 15; i++) m[size - 15 + i][8] = getBit(bits, i);
        m[size - 8][8] = true;
    }

    private static boolean getBit(int v, int idx) {
        return ((v >>> idx) & 1) != 0;
    }

    private static boolean[][] copyMatrix(boolean[][] src) {
        boolean[][] out = new boolean[src.length][];
        for (int i = 0; i < src.length; i++) {
            out[i] = src[i].clone();
        }
        return out;
    }

    private static int penaltyScore(boolean[][] m) {
        int n = m.length;
        int score = 0;
        for (int y = 0; y < n; y++) {
            int run = 1;
            for (int x = 1; x < n; x++) {
                if (m[y][x] == m[y][x - 1]) {
                    run++;
                    if (run == 5) score += 3;
                    else if (run > 5) score++;
                } else {
                    run = 1;
                }
            }
        }
        for (int x = 0; x < n; x++) {
            int run = 1;
            for (int y = 1; y < n; y++) {
                if (m[y][x] == m[y - 1][x]) {
                    run++;
                    if (run == 5) score += 3;
                    else if (run > 5) score++;
                } else {
                    run = 1;
                }
            }
        }
        for (int y = 0; y < n - 1; y++) {
            for (int x = 0; x < n - 1; x++) {
                boolean c = m[y][x];
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) {
                    score += 3;
                }
            }
        }
        return score;
    }

    private static final class BitBuffer {
        private byte[] buf = new byte[64];
        private int bitLen;

        void appendBits(int val, int len) {
            for (int i = len - 1; i >= 0; i--) {
                int byteIdx = bitLen >>> 3;
                if (byteIdx >= buf.length) {
                    buf = Arrays.copyOf(buf, buf.length * 2);
                }
                if (((val >>> i) & 1) != 0) {
                    buf[byteIdx] |= (byte) (1 << (7 - (bitLen & 7)));
                }
                bitLen++;
            }
        }

        int bitLength() {
            return bitLen;
        }

        byte[] toByteArray() {
            return Arrays.copyOf(buf, (bitLen + 7) / 8);
        }
    }
}
