package br.rato.atirador;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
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
    private int botoes; // botoes do mouse apertados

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
        // o jogo chama Apk.prender(true/false) para prender ou soltar o mouse
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void prender(boolean sim) {
                runOnUiThread(() -> {
                    if (sim) {
                        web.setFocusableInTouchMode(true);
                        web.requestFocus();
                        web.requestPointerCapture();
                    } else {
                        web.releasePointerCapture();
                    }
                });
            }
        }, "Apk");
        web.setOnCapturedPointerListener((view, e) -> mouse(e));
        loadGame();
        updateGame();
        checkUpdate();
    }

    /** Mouse preso: repassa movimento, botoes e rodinha para o jogo. */
    private boolean mouse(MotionEvent e) {
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) return false;
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v != 0) js("roda(" + (v > 0 ? -1 : 1) + ")");
            return true;
        }
        float dx = e.getX(), dy = e.getY();
        for (int i = 0; i < e.getHistorySize(); i++) {
            dx += e.getHistoricalX(i);
            dy += e.getHistoricalY(i);
        }
        float d = getResources().getDisplayMetrics().density;
        if (dx != 0 || dy != 0) js("mover(" + (dx / d) + "," + (dy / d) + ")");
        int agora = e.getButtonState();
        int[] bits = {MotionEvent.BUTTON_PRIMARY, MotionEvent.BUTTON_TERTIARY, MotionEvent.BUTTON_SECONDARY};
        for (int i = 0; i < bits.length; i++) { // 0 esquerdo, 1 meio, 2 direito
            if (((agora ^ botoes) & bits[i]) != 0) js("botao(" + i + "," + ((agora & bits[i]) != 0) + ")");
        }
        botoes = agora;
        return true;
    }

    private void js(String chamada) {
        web.evaluateJavascript("window.apkMouse&&apkMouse." + chamada, null);
    }

    @Override
    public void onPointerCaptureChanged(boolean preso) {
        botoes = 0;
        js("preso(" + preso + ")");
    }

    /** O Android transforma o botao direito em "Voltar"; no jogo ele e a mira. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.isFromSource(InputDevice.SOURCE_MOUSE)) return true;
        return super.dispatchKeyEvent(e);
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
