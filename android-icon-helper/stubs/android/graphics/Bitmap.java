package android.graphics;

import java.io.OutputStream;

public class Bitmap {
    public enum Config {
        ARGB_8888, RGB_565
    }

    public enum CompressFormat {
        PNG, JPEG, WEBP
    }

    public static Bitmap createBitmap(int width, int height, Config config) {
        return null;
    }

    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height) {
        return null;
    }

    public static Bitmap createScaledBitmap(Bitmap src, int dstWidth, int dstHeight, boolean filter) {
        return null;
    }

    public int getWidth() {
        return 0;
    }

    public int getHeight() {
        return 0;
    }

    public boolean compress(CompressFormat format, int quality, OutputStream stream) {
        return false;
    }

    public void recycle() {
    }
}
