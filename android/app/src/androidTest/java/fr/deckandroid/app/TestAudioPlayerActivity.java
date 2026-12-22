package fr.deckandroid.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Test-only external receiver, intentionally Java-only because the test APK runs independently. */
public class TestAudioPlayerActivity extends Activity {
    private int count(Uri uri) throws Exception {
        try (InputStream stream = getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IllegalStateException("No input stream");
            int total = 0, n;
            byte[] buffer = new byte[4096];
            while ((n = stream.read(buffer)) != -1) total += n;
            return total;
        }
    }
    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent result = new Intent("fr.deckandroid.app.TEST_AUDIO_READ_RESULT").setPackage("fr.deckandroid.app");
        try {
            Uri source = getIntent().getData();
            String mime = getIntent().getType();
            result.putExtra("mime", mime);
            List<Integer> sizes = new ArrayList<>();
            if (mime != null && mime.contains("mpegurl")) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(getContentResolver().openInputStream(source), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.isEmpty() && !line.startsWith("#")) sizes.add(count(Uri.parse(line)));
                    }
                }
            } else sizes.add(count(source));
            int[] array = new int[sizes.size()];
            for (int i = 0; i < sizes.size(); i++) array[i] = sizes.get(i);
            result.putExtra("sizes", array);
        } catch (Exception error) { result.putExtra("error", error.getClass().getSimpleName() + ": " + error.getMessage()); }
        sendBroadcast(result);
        finish();
    }
}
