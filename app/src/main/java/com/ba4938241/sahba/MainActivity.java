package com.ba4938241.sahba;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.mapper.VideoInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends AppCompatActivity {

    private WebView appWebView;
    private String pendingSharedUrl = "";
    private boolean pageLoaded = false;

    private volatile boolean ytdlpReady = false;
    private volatile boolean ffmpegReady = false;
    private volatile boolean initStarted = false;
    private volatile boolean ytdlpUpdatedOnce = false;

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        requestNeededPermissions();
        handleIncomingIntent(getIntent());
        initEnginesAsync();

        appWebView = new WebView(this);
        appWebView.setBackgroundColor(0xFF0A0F1E);
        setContentView(appWebView);

        WebSettings s = appWebView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(false);

        appWebView.addJavascriptInterface(new AndroidBridge(this), "AndroidDownloader");
        appWebView.setWebChromeClient(new WebChromeClient());
        appWebView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageLoaded = true;
                notifyEngineStatus();
                if (pendingSharedUrl != null && !pendingSharedUrl.isEmpty()) {
                    sendUrlToWeb(pendingSharedUrl);
                    pendingSharedUrl = "";
                }
            }
        });

        appWebView.loadUrl("file:///android_asset/index.html");
    }

    private void notifyEngineStatus() {
        runOnUiThread(() -> {
            if (appWebView != null && pageLoaded) {
                appWebView.evaluateJavascript(
                        "window.__onEngineStatus && window.__onEngineStatus(" + ytdlpReady + "," + ffmpegReady + ");",
                        null
                );
            }
        });
    }

    private void initEnginesAsync() {
        if (initStarted) return;
        initStarted = true;
        new Thread(() -> {
            try {
                YoutubeDL.getInstance().init(getApplicationContext());
                ytdlpReady = true;
            } catch (Exception ignored) {
                ytdlpReady = false;
            }
            try {
                FFmpeg.getInstance().init(getApplicationContext());
                ffmpegReady = true;
            } catch (Exception ignored) {
                ffmpegReady = false;
            }
            notifyEngineStatus();
        }).start();
    }

    private boolean ensureEnginesReady() {
        if (!ytdlpReady) {
            try {
                YoutubeDL.getInstance().init(getApplicationContext());
                ytdlpReady = true;
            } catch (Exception ignored) {
                return false;
            }
        }
        if (!ffmpegReady) {
            try {
                FFmpeg.getInstance().init(getApplicationContext());
                ffmpegReady = true;
            } catch (Exception ignored) {
                ffmpegReady = false;
            }
        }
        notifyEngineStatus();
        return true;
    }

    private File getSahbaDir() {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Sahba");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void deleteRecursive(File fileOrDir) {
        if (fileOrDir == null || !fileOrDir.exists()) return;
        if (fileOrDir.isDirectory()) {
            File[] children = fileOrDir.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        fileOrDir.delete();
    }

    private String sanitizeFilename(String name, String fallbackExt) {
        String clean = (name == null ? "" : name)
                .replaceAll("[\\\\/:*?\"<>|\\r\\n]+", "_")
                .replaceAll("\\s+", " ")
                .trim();
        if (clean.isEmpty()) {
            clean = "video_" + System.currentTimeMillis() + "." + fallbackExt;
        }
        if (clean.length() > 90) {
            int dot = clean.lastIndexOf('.');
            String ext = (dot > 0 && dot >= clean.length() - 6) ? clean.substring(dot) : "." + fallbackExt;
            clean = clean.substring(0, 80).trim() + ext;
        }
        return clean;
    }

    private String getMimeType(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".m4a")) return "audio/mp4";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        return "video/mp4";
    }

    private void scanSingleFile(File f) {
        try {
            MediaScannerConnection.scanFile(
                    getApplicationContext(),
                    new String[]{f.getAbsolutePath()},
                    new String[]{getMimeType(f.getName())},
                    null
            );
        } catch (Exception ignored) {
        }
    }

    /**
     * Atomically publishes a verified temp file to public Downloads/Sahba
     * via MediaStore on Android 10+ (or direct stream copy on older versions).
     */
    private String saveVerifiedToPublicDownloads(File sourceFile) throws Exception {
        if (sourceFile == null || !sourceFile.exists() || sourceFile.length() < 8192) {
            throw new Exception("الملف الناتج تالف أو فارغ، جرب جودة ثانية.");
        }

        String ext = "mp4";
        int dot = sourceFile.getName().lastIndexOf('.');
        if (dot > 0 && dot < sourceFile.getName().length() - 1) {
            ext = sourceFile.getName().substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        String finalName = sanitizeFilename(sourceFile.getName(), ext);
        String mime = getMimeType(finalName);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, finalName);
            values.put(MediaStore.Downloads.MIME_TYPE, mime);
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Sahba");
            values.put(MediaStore.Downloads.IS_PENDING, 1);

            Uri itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (itemUri == null) {
                throw new Exception("تعذر إنشاء الملف في مجلد التنزيلات.");
            }

            try (InputStream in = new BufferedInputStream(new FileInputStream(sourceFile), 65536);
                 OutputStream out = resolver.openOutputStream(itemUri)) {
                if (out == null) throw new Exception("تعذر الكتابة إلى الملف.");
                byte[] buf = new byte[65536];
                int len;
                while ((len = in.read(buf)) != -1) {
                    out.write(buf, 0, len);
                }
                out.flush();
            } catch (Exception e) {
                resolver.delete(itemUri, null, null);
                throw e;
            }

            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            resolver.update(itemUri, values, null, null);
            return finalName;
        } else {
            File outDir = getSahbaDir();
            File dest = new File(outDir, finalName);
            try (InputStream in = new BufferedInputStream(new FileInputStream(sourceFile), 65536);
                 OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[65536];
                int len;
                while ((len = in.read(buf)) != -1) {
                    out.write(buf, 0, len);
                }
                out.flush();
            }
            scanSingleFile(dest);
            return dest.getName();
        }
    }

    /**
     * Checks with Android's native MediaExtractor whether a video file uses
     * H.264 (video/avc), which plays reliably in Infinix/XOS Gallery and all Android players.
     */
    private boolean isVideoH264Compatible(File file) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            int count = extractor.getTrackCount();
            boolean hasVideo = false;
            for (int i = 0; i < count; i++) {
                MediaFormat fmt = extractor.getTrackFormat(i);
                String mime = fmt.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    hasVideo = true;
                    return "video/avc".equalsIgnoreCase(mime);
                }
            }
            return !hasVideo;
        } catch (Exception ignored) {
            return true;
        } finally {
            try { extractor.release(); } catch (Exception ignored) {}
        }
    }

    private File findBestOutputFile(File tempDir) {
        File[] files = tempDir.listFiles();
        if (files == null) return null;
        File best = null;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (n.endsWith(".part") || n.endsWith(".ytdl") || n.endsWith(".temp") || n.endsWith(".json")) continue;
            if (n.endsWith(".mp4") || n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".mkv") || n.endsWith(".webm")) {
                if (best == null || f.length() > best.length()) {
                    best = f;
                }
            }
        }
        return best;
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
        if (m.find()) return m.group();
        return text.trim();
    }

    private void sendUrlToWeb(final String url) {
        final String safe = JSONObject.quote(url);
        runOnUiThread(() -> {
            if (appWebView != null) {
                appWebView.evaluateJavascript("window.__onSharedUrl && window.__onSharedUrl(" + safe + ");", null);
            }
        });
    }

    private void requestNeededPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_MEDIA_VIDEO);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_MEDIA_AUDIO);
            }
        } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
        }
        if (!perms.isEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toArray(new String[0]), 101);
        }
    }

    @Override
    public void onBackPressed() {
        if (appWebView != null && appWebView.canGoBack()) {
            appWebView.goBack();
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
        public String getEngineStatus() {
            return "{\"ytdlp\":" + ytdlpReady + ",\"ffmpeg\":" + ffmpegReady + "}";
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
        public void showToast(String msg) {
            runOnUiThread(() -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void openDownloads() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS);
                    ctx.startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(ctx, "Downloads / Sahba", Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface
        public String listFiles() {
            JSONArray arr = new JSONArray();
            try {
                File dir = getSahbaDir();
                File[] files = dir.listFiles();
                if (files != null) {
                    Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                    for (File f : files) {
                        if (!f.isFile()) continue;
                        String name = f.getName();
                        String lower = name.toLowerCase(Locale.ROOT);
                        if (lower.endsWith(".part") || lower.endsWith(".ytdl") || lower.endsWith(".temp")) continue;
                        if (f.length() < 1024) continue;
                        JSONObject o = new JSONObject();
                        o.put("name", name);
                        o.put("path", f.getAbsolutePath());
                        o.put("uri", Uri.fromFile(f).toString());
                        o.put("size", f.length());
                        o.put("isAudio", lower.endsWith(".mp3") || lower.endsWith(".m4a"));
                        arr.put(o);
                    }
                }
            } catch (Exception ignored) {
            }
            return arr.toString();
        }

        @JavascriptInterface
        public void openExternalPlayer(String path) {
            runOnUiThread(() -> {
                try {
                    File f = new File(path);
                    if (!f.exists()) {
                        Toast.makeText(ctx, "الملف غير موجود", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".provider", f);
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(uri, getMimeType(f.getName()));
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    ctx.startActivity(Intent.createChooser(intent, "تشغيل باستخدام"));
                } catch (Exception e) {
                    Toast.makeText(ctx, "تعذر فتح المشغل الخارجي", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void shareFile(String path) {
            runOnUiThread(() -> {
                try {
                    File f = new File(path);
                    if (!f.exists()) {
                        Toast.makeText(ctx, "الملف غير موجود", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".provider", f);
                    Intent intent = new Intent(Intent.ACTION_SEND);
                    intent.setType(getMimeType(f.getName()));
                    intent.putExtra(Intent.EXTRA_STREAM, uri);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    ctx.startActivity(Intent.createChooser(intent, "مشاركة الملف"));
                } catch (Exception e) {
                    Toast.makeText(ctx, "تعذرت المشاركة", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public boolean deleteFile(String path) {
            try {
                File f = new File(path);
                if (f.exists() && f.getAbsolutePath().contains("Sahba")) {
                    boolean ok = f.delete();
                    MediaScannerConnection.scanFile(getApplicationContext(), new String[]{f.getAbsolutePath()}, null, null);
                    return ok;
                }
            } catch (Exception ignored) {
            }
            return false;
        }

        @JavascriptInterface
        public void cancelDownload(final String reqId) {
            try {
                YoutubeDL.getInstance().destroyProcessById(reqId);
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void ytdlpGetInfo(final String reqId, final String urlStr, final boolean allowPlaylist) {
            new Thread(() -> {
                String jsonOut = "";
                String errOut = "";
                try {
                    if (!ensureEnginesReady()) {
                        throw new Exception("تعذر تشغيل محرك التنزيل.");
                    }
                    VideoInfo info = null;
                    try {
                        YoutubeDLRequest request = new YoutubeDLRequest(urlStr);
                        if (!allowPlaylist) request.addOption("--no-playlist");
                        request.addOption("--no-check-certificates");
                        request.addOption("-f", "best[ext=mp4]/best");
                        info = YoutubeDL.getInstance().getInfo(request);
                    } catch (Exception firstErr) {
                        if (!ytdlpUpdatedOnce) {
                            ytdlpUpdatedOnce = true;
                            try {
                                YoutubeDL.getInstance().updateYoutubeDL(getApplicationContext(), YoutubeDL.UpdateChannel.STABLE.INSTANCE);
                            } catch (Exception ignored) {}
                            YoutubeDLRequest retryReq = new YoutubeDLRequest(urlStr);
                            if (!allowPlaylist) retryReq.addOption("--no-playlist");
                            retryReq.addOption("--no-check-certificates");
                            retryReq.addOption("-f", "best[ext=mp4]/best");
                            info = YoutubeDL.getInstance().getInfo(retryReq);
                        } else {
                            throw firstErr;
                        }
                    }

                    JSONObject obj = new JSONObject();
                    obj.put("title", info.getTitle() != null ? info.getTitle() : "فيديو");
                    obj.put("uploader", info.getUploader() != null ? info.getUploader() : "");
                    obj.put("duration", info.getDuration());
                    obj.put("thumbnail", info.getThumbnail() != null ? info.getThumbnail() : "");
                    obj.put("ffmpeg", ffmpegReady);
                    jsonOut = obj.toString();
                } catch (Exception e) {
                    errOut = e.getMessage() != null ? e.getMessage() : "تعذر جلب الرابط";
                }

                final String fId = JSONObject.quote(reqId);
                final String fJson = JSONObject.quote(jsonOut);
                final String fErr = JSONObject.quote(errOut);
                runOnUiThread(() -> {
                    if (appWebView != null) {
                        appWebView.evaluateJavascript("window.__onYtdlpInfo && window.__onYtdlpInfo(" + fId + "," + fJson + "," + fErr + ");", null);
                    }
                });
            }).start();
        }

        @JavascriptInterface
        public void ytdlpDownload(final String reqId, final String urlStr, final String qualityMode, final boolean allowPlaylist) {
            new Thread(() -> {
                boolean ok = false;
                String errOut = "";
                String savedName = "";
                File tempDir = new File(getCacheDir(), "dl_" + reqId + "_" + System.currentTimeMillis());

                try {
                    if (!ensureEnginesReady()) {
                        throw new Exception("تعذر تشغيل محرك التنزيل.");
                    }
                    if (!tempDir.exists()) tempDir.mkdirs();

                    YoutubeDLRequest request = new YoutubeDLRequest(urlStr);
                    if (!allowPlaylist) request.addOption("--no-playlist");
                    request.addOption("--no-mtime");
                    request.addOption("--no-warnings");
                    request.addOption("--no-check-certificates");
                    request.addOption("--retries", "5");
                    request.addOption("--fragment-retries", "5");

                    if ("mp3".equals(qualityMode)) {
                        if (ffmpegReady) {
                            request.addOption("-x");
                            request.addOption("--audio-format", "mp3");
                            request.addOption("--audio-quality", "0");
                        } else {
                            request.addOption("-f", "bestaudio[ext=m4a]/bestaudio");
                        }
                    } else {
                        // Force H.264 (avc1) + AAC (m4a) sort order so Facebook/Instagram/YouTube never pick AV1/VP9!
                        String maxRes = "1080".equals(qualityMode) ? "1080"
                                : ("720".equals(qualityMode) ? "720"
                                : ("480".equals(qualityMode) ? "480" : "1080"));
                        request.addOption("-S", "vcodec:h264,res:" + maxRes + ",acodec:m4a");
                        String formatStr = ffmpegReady
                                ? "bestvideo[vcodec^=avc1][height<=" + maxRes + "]+bestaudio[acodec^=mp4a]/best[vcodec^=avc1][height<=" + maxRes + "]/bestvideo[vcodec^=h264]+bestaudio[acodec^=mp4a]/best[vcodec^=h264]/bestvideo[vcodec!=av01][vcodec!=vp9][vcodec!=vp09]+bestaudio/best[ext=mp4]/best"
                                : "best[vcodec^=avc1][ext=mp4]/best[ext=mp4]/best";
                        request.addOption("-f", formatStr);
                        if (ffmpegReady) {
                            request.addOption("--merge-output-format", "mp4");
                            request.addOption("--remux-video", "mp4");
                            request.addOption("--postprocessor-args", "ffmpeg:-movflags +faststart");
                        }
                    }

                    request.addOption("-o", tempDir.getAbsolutePath() + "/%(title).55B_%(id)s.%(ext)s");

                    final String fId = JSONObject.quote(reqId);
                    YoutubeDL.getInstance().execute(request, reqId, (progress, etaInSeconds, line) -> {
                        final float p = Math.max(0, Math.min(100, progress));
                        runOnUiThread(() -> {
                            if (appWebView != null) {
                                appWebView.evaluateJavascript(
                                        "window.__onYtdlpProgress && window.__onYtdlpProgress(" + fId + "," + p + "," + etaInSeconds + ",'dl');",
                                        null
                                );
                            }
                        });
                        return kotlin.Unit.INSTANCE;
                    });

                    // Atomic verification + publish stage
                    runOnUiThread(() -> {
                        if (appWebView != null) {
                            appWebView.evaluateJavascript(
                                    "window.__onYtdlpProgress && window.__onYtdlpProgress(" + fId + ",99,0,'verify');",
                                    null
                            );
                        }
                    });

                    if (allowPlaylist) {
                        File[] all = tempDir.listFiles();
                        int count = 0;
                        if (all != null) {
                            for (File f : all) {
                                String n = f.getName().toLowerCase(Locale.ROOT);
                                if (f.isFile() && f.length() >= 8192 && !n.endsWith(".part") && !n.endsWith(".ytdl") && !n.endsWith(".temp")) {
                                    savedName = saveVerifiedToPublicDownloads(f);
                                    count++;
                                }
                            }
                        }
                        if (count == 0) throw new Exception("لم يتم حفظ أي ملف صالح.");
                    } else {
                        File outputFile = findBestOutputFile(tempDir);
                        if (outputFile == null) {
                            throw new Exception("تعذر العثور على ملف فيديو مكتمل.");
                        }
                        if (!"mp3".equals(qualityMode) && !isVideoH264Compatible(outputFile)) {
                            // Codec was AV1/VP9 (causes gray broken icon on Infinix/XOS Gallery!)
                            // Retry forcing H.264 / progressive MP4 stream.
                            runOnUiThread(() -> {
                                if (appWebView != null) {
                                    appWebView.evaluateJavascript(
                                            "window.__onYtdlpProgress && window.__onYtdlpProgress(" + fId + ",99,0,'fixcodec');",
                                            null
                                    );
                                }
                            });
                            deleteRecursive(tempDir);
                            tempDir.mkdirs();

                            YoutubeDLRequest h264Req = new YoutubeDLRequest(urlStr);
                            h264Req.addOption("--no-playlist");
                            h264Req.addOption("--no-mtime");
                            h264Req.addOption("--no-warnings");
                            h264Req.addOption("--no-check-certificates");
                            h264Req.addOption("-S", "vcodec:h264,acodec:m4a");
                            h264Req.addOption("-f", "hd/best[vcodec^=avc1][ext=mp4]/sd/best[vcodec!=av01][vcodec!=vp9][vcodec!=vp09][ext=mp4]/best[ext=mp4]");
                            h264Req.addOption("--merge-output-format", "mp4");
                            if (ffmpegReady) {
                                h264Req.addOption("--postprocessor-args", "ffmpeg:-movflags +faststart");
                            }
                            h264Req.addOption("-o", tempDir.getAbsolutePath() + "/%(title).55B_%(id)s.%(ext)s");
                            YoutubeDL.getInstance().execute(h264Req, reqId + "_h264", (p2, eta2, l2) -> kotlin.Unit.INSTANCE);
                            File fixed = findBestOutputFile(tempDir);
                            if (fixed != null && fixed.length() >= 8192) {
                                outputFile = fixed;
                            }
                        }
                        savedName = saveVerifiedToPublicDownloads(outputFile);
                    }

                    ok = true;
                } catch (Exception e) {
                    errOut = e.getMessage() != null ? e.getMessage() : "فشل التنزيل";
                } finally {
                    deleteRecursive(tempDir);
                }

                final String fId = JSONObject.quote(reqId);
                final String fErr = JSONObject.quote(errOut);
                final String fName = JSONObject.quote(savedName);
                final boolean fOk = ok;
                runOnUiThread(() -> {
                    if (appWebView != null) {
                        appWebView.evaluateJavascript(
                                "window.__onYtdlpDone && window.__onYtdlpDone(" + fId + "," + fOk + "," + fErr + "," + fName + ");",
                                null
                        );
                    }
                    if (fOk) {
                        Toast.makeText(ctx, "تم فحص الملف وحفظه بأمان في ملفاتي ✓", Toast.LENGTH_SHORT).show();
                    }
                });
            }).start();
        }

        @JavascriptInterface
        public void updateYtdlp() {
            new Thread(() -> {
                try {
                    if (!ensureEnginesReady()) return;
                    YoutubeDL.getInstance().updateYoutubeDL(getApplicationContext(), YoutubeDL.UpdateChannel.STABLE.INSTANCE);
                    runOnUiThread(() -> Toast.makeText(ctx, "تم تحديث المحرك بنجاح", Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(ctx, "تعذر التحديث الآن", Toast.LENGTH_SHORT).show());
                }
            }).start();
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
                    if (appWebView != null) {
                        appWebView.evaluateJavascript(
                                "window.__onNativeHttp && window.__onNativeHttp(" + finalId + "," + finalStatus + "," + finalBody + "," + finalErr + ");",
                                null
                        );
                    }
                });
            }).start();
        }
    }
}
