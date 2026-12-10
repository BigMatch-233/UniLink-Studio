package android.content.pm;
import android.graphics.drawable.Drawable;
public abstract class PackageManager {
    public abstract ApplicationInfo getApplicationInfo(String packageName, int flags) throws Exception;
    public abstract CharSequence getApplicationLabel(ApplicationInfo info);
    public abstract Drawable getApplicationIcon(ApplicationInfo info);
}
