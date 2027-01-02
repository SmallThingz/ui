// SPDX-License-Identifier: MIT
// Device-side fixture helper only; never include this source in a production APK.
package smallthingz.qa.icons;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.Base64;
import org.json.JSONObject;
import java.io.InputStream;
import java.security.MessageDigest;

/** Normal package-resource inflation from an independent fixture/package, never an app theme. */
public final class LauncherIconProbe {
    private LauncherIconProbe() {}
    private static final String GRAIN_ARGB =
            "d9c8b3eb19b9adde78ef4dccd98f9fef8c069bbfc9212760d0af56f77f486d0f";

    private static void require(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
    private static int id(Resources res, String pkg, String type, String name) {
        int value = res.getIdentifier(name, type, pkg);
        require(value != 0, "Missing package resource " + type + "/" + name);
        return value;
    }
    private static Bitmap bitmap(int size) {
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
    }
    private static int[] pixels(Bitmap b) {
        int[] p = new int[b.getWidth() * b.getHeight()];
        b.getPixels(p, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
        return p;
    }
    /** Fixed byte ordering, independent of Android's native bitmap representation. */
    private static byte[] argb(int[] pixels) {
        byte[] out = new byte[pixels.length * 4];
        for (int i = 0; i < pixels.length; i++) {
            int v = pixels[i], j = i * 4;
            out[j] = (byte)(v >>> 24); out[j+1] = (byte)(v >>> 16);
            out[j+2] = (byte)(v >>> 8); out[j+3] = (byte)v;
        }
        return out;
    }
    private static String hash(int[] p) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(argb(p));
        StringBuilder out = new StringBuilder();
        for (byte b : digest) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
    private static String encode(int[] p) {
        return Base64.encodeToString(argb(p), Base64.NO_WRAP);
    }
    private static int[] layer(AdaptiveIconDrawable adaptive, Drawable d, int n) {
        Bitmap b = bitmap(n);
        Canvas c = new Canvas(b);
        c.clipPath(adaptive.getIconMask());
        d.draw(c);
        int[] p = pixels(b); b.recycle(); return p;
    }

    /**
     * Resource IDs must come from the EXACT installed signed APK's binary manifest.
     * Use roundId == 0 only when that manifest has no independent android:roundIcon.
     * n is a physical pixel bound; 48 is the low-density floor. Also run at ceil(48*density).
     */
    public static JSONObject inspect(Context independentFixture, String pkg, long version,
                                     int iconId, int roundId, int n, boolean round) throws Exception {
        require(Build.VERSION.SDK_INT >= 31, "Dynamic Material requires API 31+");
        require(!independentFixture.getPackageName().equals(pkg), "Fixture must be a different package");
        require(n >= 48 && n <= 512, "Use real launcher-sized bounds");
        PackageManager pm = independentFixture.getPackageManager();
        PackageInfo info = pm.getPackageInfo(pkg, 0);
        require(info.getLongVersionCode() == version, "Installed version mismatch");
        ApplicationInfo app = pm.getApplicationInfo(pkg, 0);
        Resources res = pm.getResourcesForApplication(app);
        require(iconId != 0 && (app.icon == iconId || (roundId != 0 && app.icon == roundId)),
                "ApplicationInfo icon is not one of the manifest resources");
        int selected = round && roundId != 0 ? roundId : iconId;
        require(res.getResourcePackageName(selected).equals(pkg), "Manifest resource owner mismatch");
        Drawable raw = res.getDrawable(selected, null);  // null app theme, intentionally
        require(raw instanceof AdaptiveIconDrawable, "Manifest target is not adaptive");
        AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) raw;
        adaptive.setBounds(0, 0, n, n);
        require(adaptive.getBackground() != null && adaptive.getForeground() != null, "Missing adaptive layer");

        int color = res.getColor(id(res, pkg, "color", "native_launcher_surface_accent"), null);
        int frameworkId = res.getIdentifier(Build.VERSION.SDK_INT >= 34 ? "system_primary_dark" :
                "system_accent1_200", "color", "android");
        require(frameworkId != 0 && color == res.getColor(frameworkId, null),
                "Foreground accent did not resolve the current framework Material value");
        require(color != Color.WHITE, "Current palette has no contrast with white; choose another owned palette");
        require(res.getColor(id(res, pkg, "color", "native_amoled_foreground_fill"), null) ==
                0xff0e0e0e, "Original fixed charcoal base changed");

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inPremultiplied = false;
        Bitmap grain;
        try (InputStream stream = res.openRawResource(id(res, pkg, "drawable", "native_launcher_grain_tile"))) {
            grain = BitmapFactory.decodeStream(stream, null, options);
        }
        require(grain != null && grain.getWidth() == 64 && grain.getHeight() == 64, "Grain dimensions changed");
        String actualGrain = hash(pixels(grain)); grain.recycle();
        require(GRAIN_ARGB.equals(actualGrain), "Original decoded grain pixels changed: " + actualGrain);

        // Reuse the actual adaptive child bounds, including platform overscan, and its mask.
        int[] bg = layer(adaptive, adaptive.getBackground(), n);
        Drawable reference = res.getDrawable(id(res, pkg, "drawable", "native_launcher_plate"), null);
        reference.setBounds(new Rect(adaptive.getBackground().getBounds()));
        require(java.util.Arrays.equals(bg, layer(adaptive, reference, n)),
                "Packaged adaptive background is not the original shared charcoal plate");
        int[] fg = layer(adaptive, adaptive.getForeground(), n);
        int accentCore = 0, whiteCore = 0;
        for (int p : fg) {
            if (p == color) accentCore++;
            if (p == Color.WHITE) whiteCore++;
        }
        require(accentCore >= 2 && whiteCore >= 2,
                "Selected accent or untinted white mark is illegible at " + n + " pixels");

        Bitmap mask = bitmap(n);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG); paint.setColor(Color.WHITE);
        new Canvas(mask).drawPath(adaptive.getIconMask(), paint);
        int[] maskPixels = pixels(mask); mask.recycle();
        Bitmap complete = bitmap(n); adaptive.draw(new Canvas(complete));
        int[] normal = pixels(complete); complete.recycle();

        // Only synthetic icon pixels, no app/account data or home-screen capture.
        JSONObject result = new JSONObject();
        result.put("package", pkg); result.put("version", version);
        result.put("manifestKind", round ? "round" : "normal");
        result.put("sameManifestResource", roundId == 0 || roundId == iconId);
        result.put("manifestResource", res.getResourceName(selected));
        result.put("sdk", Build.VERSION.SDK_INT); result.put("sizePx", n);
        result.put("accentArgb", String.format(java.util.Locale.ROOT, "%08x", color));
        result.put("grainArgbSha256", actualGrain);
        result.put("accentCorePixels", accentCore); result.put("whiteCorePixels", whiteCore);
        result.put("maskArgb", encode(maskPixels)); result.put("plateArgb", encode(bg));
        result.put("foregroundArgb", encode(fg)); result.put("normalArgb", encode(normal));
        return result;
    }
}
