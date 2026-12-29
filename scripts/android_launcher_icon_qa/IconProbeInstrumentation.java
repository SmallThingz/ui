package smallthingz.qa.icons;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import org.json.JSONObject;

/** Disposable independent package-context probe; no real app execution or permissions. */
public final class IconProbeInstrumentation extends Instrumentation {
    private Bundle request;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        request = arguments;
        start();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            String pkg = request.getString("package");
            if (!Arrays.asList("dev.myfm", "dev.mykb", "app.smallthings.airbridge",
                    "com.smallthingz.centeral").contains(pkg)) throw new IllegalArgumentException("Unknown owned package");
            long version = Long.parseLong(request.getString("version"));
            int icon = Integer.decode(request.getString("icon"));
            int round = Integer.decode(request.getString("round", "0"));
            int size = Integer.parseInt(request.getString("size", "48"));
            boolean isRound = Boolean.parseBoolean(request.getString("isRound", "false"));
            JSONObject receipt = LauncherIconProbe.inspect(getContext(), pkg, version, icon, round, size, isRound);
            byte[] bytes = receipt.toString().getBytes(StandardCharsets.UTF_8);
            File file = new File(getContext().getFilesDir(), "launcher-icon-receipt.json");
            Files.write(file.toPath(), bytes);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            result.putString("receipt", file.getName());
            result.putInt("bytes", bytes.length);
            result.putString("sha256", hex.toString());
            result.putString("accent", receipt.getString("accentArgb"));
            result.putInt("accentCore", receipt.getInt("accentCorePixels"));
            result.putInt("whiteCore", receipt.getInt("whiteCorePixels"));
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("error", failure.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
