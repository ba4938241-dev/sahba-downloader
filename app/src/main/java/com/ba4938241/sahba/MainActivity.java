package com.ba4938241.sahba;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends AppCompatActivity {

    private WebView webView;
    private String pendingSharedUrl = "";
    private boolean pageLoaded = false;

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        requestNeededPermissions();
        handleIncomingIntent(getIntent());

        webView = new WebView(this);
        webView.setBackgroundColor(0xFF0B1020);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setMediaPlaybackRequiresUserGesture(false);

        webView.addJavascriptInterface(new AndroidBridge(this), "AndroidDownloader");
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageLoaded = true;
                if (pendingSharedUrl != null && !pendingSharedUrl.isEmpty()) {
                    sendUrlToWeb(pendingSharedUrl);
                    pendingSharedUrl = "";
                }
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
        if (pageLoaded && pendingSharedUrl != null && !pendingSharedUrl.isEmpty()) {
            sendUrlToWeb(pendingSharedUrl);
            pendingSharedUrl = "";
        }
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String type = intent.getType();
        if (Intent.ACTION_SEND.equals(action) && type != null && type.startsWith("text/")) {
            String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (sharedText != null && !sharedText.isEmpty()) {
                pendingSharedUrl = extractFirstUrl(sharedText);
            }
        }
    }

    private String extractFirstUrl(String text) {
        Pattern p = Pattern.compile("https?://\\S+");
        Matcher m = p.matcher(text);
        if (m.find()) {
            return m.group();
        }
        return text.trim();
    }

    private void sendUrlToWeb(final String url) {
        final String safe = JSONObject.quote(url);
        runOnUiThread(() -> {
            if (webView != null) {
                webView.evaluateJavascript("window.__onSharedUrl && window.__onSharedUrl(" + safe + ");", null);
            }
        });
    }

    private void requestNeededPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
        }
        if (!perms.isEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toArray(new String[0]), 101);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    public class AndroidBridge {
        private final Context ctx;

        public AndroidBridge(Context ctx) {
            this.ctx = ctx;
        }

        @JavascriptInterface
        public String getClipboardText() {
            try {
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null) {
                    ClipData.Item item = cm.getPrimaryClip().getItemAt(0);
                    if (item != null && item.getText() != null) {
                        return item.getText().toString();
                    }
                }
            } catch (Exception ignored) {
            }
            return "";
        }

        @JavascriptInterface
        public void copyText(String text) {
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("Sahba", text));
                        Toast.makeText(ctx, "تم النسخ", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public void showToast(String msg) {
            runOnUiThread(() -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void openUrl(String url) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    ctx.startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(ctx, "تعذر فتح الرابط", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void openDownloads() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS);
                    ctx.startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(ctx, "افتح مدير الملفات > التنزيلات > Sahba", Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface
        public boolean downloadFile(String url, String filename, String title) {
            try {
                if (url == null || url.trim().isEmpty()) return false;
                String safeName = filename.replaceAll("[^a-zA-Z0-9._-]", "_");
                if (safeName.isEmpty()) {
                    safeName = "sahba_" + System.currentTimeMillis() + ".mp4";
                }

                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                request.setTitle(title != null && !title.isEmpty() ? title : safeName);
                request.setDescription("جاري التحميل عبر تطبيق سحبة...");
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setAllowedOverMetered(true);
                request.setAllowedOverRoaming(true);
                request.addRequestHeader("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Sahba/" + safeName);

                DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) {
                    dm.enqueue(request);
                    runOnUiThread(() -> Toast.makeText(ctx, "بدأ التحميل! تابع شريط الإشعارات", Toast.LENGTH_SHORT).show());
                    return true;
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(ctx, "فشل بدء التحميل: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
            return false;
        }

        @JavascriptInterface
        public void httpRequest(final String reqId, final String urlStr, final String method,
                                final String headersJson, final String bodyStr) {
            new Thread(() -> {
                HttpURLConnection conn = null;
                int status = 0;
                String responseBody = "";
                String errorMsg = "";
                try {
                    URL url = new URL(urlStr);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod(method != null && !method.isEmpty() ? method : "GET");
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(20000);
                    conn.setInstanceFollowRedirects(true);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");

                    if (headersJson != null && !headersJson.isEmpty()) {
                        JSONObject headers = new JSONObject(headersJson);
                        Iterator<String> keys = headers.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            conn.setRequestProperty(k, headers.optString(k));
                        }
                    }

                    if (bodyStr != null && !bodyStr.isEmpty() && ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method))) {
                        conn.setDoOutput(true);
                        byte[] bytes = bodyStr.getBytes(StandardCharsets.UTF_8);
                        try (OutputStream os = conn.getOutputStream()) {
                            os.write(bytes);
                        }
                    }

                    status = conn.getResponseCode();
                    InputStream is = (status >= 200 && status < 400) ? conn.getInputStream() : conn.getErrorStream();
                    if (is != null) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) {
                            sb.append(line).append('\n');
                        }
                        br.close();
                        responseBody = sb.toString();
                    }
                } catch (Exception e) {
                    errorMsg = e.getMessage() != null ? e.getMessage() : "Connection error";
                } finally {
                    if (conn != null) conn.disconnect();
                }

                final int finalStatus = status;
                final String finalBody = JSONObject.quote(responseBody);
                final String finalErr = JSONObject.quote(errorMsg);
                final String finalId = JSONObject.quote(reqId);

                runOnUiThread(() -> {
                    if (webView != null) {
                        String js = "window.__onNativeHttp && window.__onNativeHttp("
                                + finalId + "," + finalStatus + "," + finalBody + "," + finalErr + ");";
                        webView.evaluateJavascript(js, null);
                    }
                });
            }).start();
        }
    }
}
