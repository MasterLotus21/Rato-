package br.rato.atirador;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private WebView web;
    private volatile String current = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        setContentView(web);
        loadGame();
        updateGame();
        checkUpdate();
    }

    /** Abre o jogo baixado por ultimo; se nao houver, o que veio no APK. */
    private void loadGame() {
        File saved = new File(getFilesDir(), "index.html");
        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        if (prefs.getInt("apk", 0) != BuildConfig.VERSION_CODE) {
            saved.delete(); // APK novo: descarta o jogo guardado
            prefs.edit().putInt("apk", BuildConfig.VERSION_CODE).apply();
        }
        try (InputStream in = saved.exists() ? new FileInputStream(saved) : getAssets().open("index.html")) {
            current = read(in);
            web.loadDataWithBaseURL("file:///android_asset/", current, "text/html", "UTF-8", null);
        } catch (Exception e) {
            web.loadUrl("file:///android_asset/index.html");
        }
    }

    /** Baixa o index.html do repositorio e aplica sem instalar outro APK. */
    private void updateGame() {
        final long started = System.currentTimeMillis();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://raw.githubusercontent.com/" + BuildConfig.REPO + "/main/index.html").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setUseCaches(false);
                if (c.getResponseCode() != 200) return;
                String html;
                try (InputStream in = c.getInputStream()) { html = read(in); }
                if (!html.trim().endsWith("</html>") || html.equals(current)) return;
                File temp = new File(getFilesDir(), "novo.html");
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(html.getBytes("UTF-8"));
                }
                if (!temp.renameTo(new File(getFilesDir(), "index.html"))) return;
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    // recarrega so durante a abertura, para nao interromper uma partida
                    if (System.currentTimeMillis() - started < 4000) loadGame();
                    else Toast.makeText(this, "Jogo atualizado! Feche e abra de novo.", Toast.LENGTH_LONG).show();
                });
            } catch (Exception ignored) {
                // sem internet: segue com a versao guardada
            }
        }).start();
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    /** Procura no GitHub uma versao mais nova que a instalada. */
    private void checkUpdate() {
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://api.github.com/repos/" + BuildConfig.REPO + "/releases/latest").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                if (c.getResponseCode() != 200) return;
                JSONObject r;
                try (InputStream in = c.getInputStream()) { r = new JSONObject(read(in)); }
                int latest = Integer.parseInt(r.getString("tag_name").substring(1));
                if (latest <= BuildConfig.VERSION_CODE) return;
                String apk = r.getJSONArray("assets").getJSONObject(0).getString("browser_download_url");
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    new AlertDialog.Builder(this)
                            .setTitle("Atualização disponível")
                            .setMessage("Saiu uma versão nova do jogo. Baixar agora?")
                            .setPositiveButton("Baixar", (d, w) ->
                                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(apk))))
                            .setNegativeButton("Depois", null)
                            .show();
                });
            } catch (Exception ignored) {
                // sem internet: o jogo funciona normalmente
            }
        }).start();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onPause() { super.onPause(); web.onPause(); }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); }
}
