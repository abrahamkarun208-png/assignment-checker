package in.assignmentchecker.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Assignment Checker Android app.
 *
 * Hosts the bundled web app (assets/index.html + vendored pdf.js/jsPDF/
 * fonts) in a full-screen WebView, served from the synthetic origin
 * https://assignmentchecker.local/ via shouldInterceptRequest. A real
 * https origin (instead of file://) makes IndexedDB, localStorage and
 * the pdf.js Web Worker behave like in Chrome, fully offline.
 *
 * All web storage lives in app-private storage, so closing/exiting the
 * app and reopening it resumes drafts. Data is lost only if the app is
 * uninstalled or its storage is cleared in Android Settings; updates
 * must be installed over the existing app.
 *
 * JS bridge contract (window.AndroidBridge) is documented in README.md.
 * The bundled page adapts its AssignmentCheckerNative save/share hook
 * onto this bridge's chunked transfer.
 */
public class MainActivity extends Activity {

    private static final int REQ_FILE_CHOOSER = 1001;
    private static final String LOCAL_HOST = "assignmentchecker.local";
    private static final String START_URL = "https://" + LOCAL_HOST + "/index.html";
    private static final String UPDATE_API =
            "https://api.github.com/repos/abrahamkarun208-png/assignment-checker/releases/latest";
    private static final long UPDATE_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private boolean updateCheckRunning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // localStorage
        s.setDatabaseEnabled(true);            // IndexedDB
        s.setAllowFileAccess(false);           // assets served via intercept
        s.setAllowContentAccess(true);         // content:// from file picker
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        // The web app implements its own page zoom; native zoom controls off.
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view,
                                                              WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (LOCAL_HOST.equals(uri.getHost())) {
                    return serveAsset(uri.getPath());
                }
                return null; // verse APIs etc. go to the network
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("https://" + LOCAL_HOST + "/")
                        || url.startsWith("about:")
                        || url.startsWith("data:")
                        || url.startsWith("blob:")) {
                    return false;
                }
                // External links (help/attribution pages) open in the browser.
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = params.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    filePathCallback = null;
                    callback.onReceiveValue(null);
                    toast("No file picker available");
                    return false;
                }
                return true;
            }
        });

        // Fallback for plain <a download> / blob: exports that do not use
        // the bridge: fetch the blob in-page and hand base64 to the bridge.
        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent,
                                        String contentDisposition, String mimeType,
                                        long contentLength) {
                String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
                if (url.startsWith("blob:") || url.startsWith("data:")) {
                    String js = "(function(){"
                            + "fetch(" + jsString(url) + ").then(function(r){return r.blob();})"
                            + ".then(function(b){var fr=new FileReader();"
                            + "fr.onload=function(){AndroidBridge.saveBase64File("
                            + jsString(fileName) + "," + jsString(mimeType == null ? "application/octet-stream" : mimeType)
                            + ",fr.result);};fr.readAsDataURL(b);})"
                            + ".catch(function(e){AndroidBridge.reportError('Download failed: '+e);});"
                            + "})();";
                    webView.evaluateJavascript(js, null);
                } else {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Exception ignored) {
                        toast("Cannot open download link");
                    }
                }
            }
        });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        }
        if (webView.getUrl() == null) {
            webView.loadUrl(START_URL);
        }

        // Quiet update check at most once a day; manual check is in the
        // page footer ("Check for app updates").
        maybeCheckForUpdates(false);
    }

    /** Serve a bundled asset for https://assignmentchecker.local/<path>. */
    private WebResourceResponse serveAsset(String path) {
        String assetPath = (path == null || path.equals("/")) ? "index.html"
                : path.startsWith("/") ? path.substring(1) : path;
        if (assetPath.contains("..")) {
            return new WebResourceResponse("text/plain", "UTF-8",
                    new java.io.ByteArrayInputStream(new byte[0]));
        }
        try {
            InputStream in = getAssets().open(assetPath);
            String mime = mimeFor(assetPath);
            String encoding = (mime.startsWith("text/") || mime.contains("javascript")
                    || mime.contains("json") || mime.contains("css")) ? "UTF-8" : null;
            return new WebResourceResponse(mime, encoding, in);
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "UTF-8",
                    new java.io.ByteArrayInputStream(new byte[0]));
        }
    }

    private static String mimeFor(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".woff")) return "font/woff";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    @Override
    protected void onPause() {
        // Flush web storage so drafts/comments survive exit; the web app
        // also autosaves on every change and on visibilitychange/pagehide.
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
        }
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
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

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    private static String jsString(String value) {
        if (value == null) return "''";
        return "'" + value.replace("\\", "\\\\").replace("'", "\\'")
                .replace("\n", "\\n").replace("\r", "\\r") + "'";
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.trim().isEmpty()) return "assignment-checker-export.pdf";
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (clean.isEmpty() || clean.equals(".") || clean.equals("..")) {
            return "assignment-checker-export.pdf";
        }
        if (clean.length() > 120) clean = clean.substring(0, 120);
        return clean;
    }

    private static byte[] decodeBase64(String data) {
        String b64 = data;
        int comma = b64.indexOf(',');
        if (b64.startsWith("data:") && comma >= 0) b64 = b64.substring(comma + 1);
        return Base64.decode(b64, Base64.DEFAULT);
    }

    private static String jsonResult(boolean ok, String detail) {
        String safe = detail == null ? "" : detail.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"ok\":" + ok + ",\"detail\":\"" + safe + "\"}";
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    /** Write bytes to Download/AssignmentChecker (MediaStore on API 29+). */
    private String saveToDownloads(String fileName, String mimeType, File source) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver resolver = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
            values.put(MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/AssignmentChecker");
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("MediaStore insert failed");
            OutputStream out = resolver.openOutputStream(uri);
            if (out == null) throw new IOException("Cannot open Downloads file");
            copyFile(source, out);
            out.close();
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            resolver.update(uri, values, null, null);
            return "Download/AssignmentChecker/" + fileName;
        }
        File dir = new File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "AssignmentChecker");
        if (!dir.exists()) dir.mkdirs();
        File dest = new File(dir, fileName);
        OutputStream out = new FileOutputStream(dest);
        copyFile(source, out);
        out.close();
        return dest.getAbsolutePath();
    }

    private static void copyFile(File source, OutputStream out) throws IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(source);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.flush();
    }

    private void shareFile(File file, String mimeType, String title) {
        Uri uri = ShareFileProvider.uriForFile(file);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(mimeType);
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        if (title != null && !title.isEmpty()) intent.putExtra(Intent.EXTRA_SUBJECT, title);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        final Intent chooser = Intent.createChooser(intent, "Share corrected PDF");
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                startActivity(chooser);
            }
        });
    }

    /* ---------------- in-app update check (GitHub Releases) ---------------- */

    private synchronized void maybeCheckForUpdates(final boolean manual) {
        if (updateCheckRunning) return;
        final SharedPreferences prefs = getSharedPreferences("updates", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (!manual && now - prefs.getLong("last_check", 0) < UPDATE_CHECK_INTERVAL_MS) {
            return;
        }
        updateCheckRunning = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    prefs.edit().putLong("last_check", System.currentTimeMillis()).apply();
                    HttpURLConnection conn = (HttpURLConnection) new URL(UPDATE_API).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "AssignmentChecker-Android");
                    if (conn.getResponseCode() != 200) {
                        if (manual) toast("Update check failed. Try again later.");
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(conn.getInputStream(), "UTF-8"));
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                    reader.close();
                    JSONObject release = new JSONObject(sb.toString());
                    String tag = release.optString("tag_name", "");
                    String latest = tag.startsWith("v") ? tag.substring(1) : tag;
                    String apkUrl = null;
                    JSONArray assets = release.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject asset = assets.optJSONObject(i);
                            if (asset != null
                                    && asset.optString("name", "").toLowerCase().endsWith(".apk")) {
                                apkUrl = asset.optString("browser_download_url", null);
                                break;
                            }
                        }
                    }
                    if (latest.isEmpty() || apkUrl == null) {
                        if (manual) toast("No update found.");
                        return;
                    }
                    if (compareVersions(latest, appVersion()) > 0) {
                        promptUpdate(latest, apkUrl);
                    } else if (manual) {
                        toast("You have the latest version (" + appVersion() + ").");
                    }
                } catch (Exception e) {
                    // Offline / no release yet: stay silent unless manual.
                    if (manual) toast("Update check failed. Check internet and try again.");
                } finally {
                    synchronized (MainActivity.this) {
                        updateCheckRunning = false;
                    }
                }
            }
        }).start();
    }

    private static int compareVersions(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9].*$", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private void promptUpdate(final String latest, final String apkUrl) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Update available: v" + latest)
                        .setMessage("A new Assignment Checker version is ready. "
                                + "Updating keeps all saved assignments, comments and drafts. "
                                + "Install it over the current app - do not uninstall first.")
                        .setPositiveButton("Download & install", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                downloadAndInstall(apkUrl);
                            }
                        })
                        .setNegativeButton("Later", null)
                        .show();
            }
        });
    }

    private void downloadAndInstall(final String apkUrl) {
        final ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Downloading update...");
        progress.setCancelable(false);
        progress.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(60000);
                    conn.setRequestProperty("User-Agent", "AssignmentChecker-Android");
                    conn.setInstanceFollowRedirects(true);
                    InputStream in = conn.getInputStream();
                    File file = new File(ShareFileProvider.sharedDir(MainActivity.this),
                            "assignment-checker-update.apk");
                    FileOutputStream out = new FileOutputStream(file);
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.close();
                    in.close();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            progress.dismiss();
                            installApk(file);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            progress.dismiss();
                            toast("Update download failed: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void installApk(File file) {
        Uri uri = ShareFileProvider.uriForFile(file);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (Exception e) {
            toast("Cannot open installer: " + e.getMessage());
        }
    }

    /** One in-progress chunked transfer from the web app. */
    private static class Transfer {
        String fileName;
        String mimeType;
        File file;
        FileOutputStream out;
    }

    /**
     * JS bridge. All save/share methods return a JSON string:
     * {"ok":bool,"detail":str} except isAndroidApp/getAppVersion/beginFile.
     * See README.md contract.
     */
    public class Bridge {
        private final Map<String, Transfer> transfers = new HashMap<String, Transfer>();

        @JavascriptInterface
        public boolean isAndroidApp() {
            return true;
        }

        @JavascriptInterface
        public String getAppVersion() {
            return appVersion();
        }

        @JavascriptInterface
        public void checkForUpdates(boolean manual) {
            maybeCheckForUpdates(manual);
        }

        @JavascriptInterface
        public void reportError(String message) {
            toast(message);
        }

        @JavascriptInterface
        public String saveBase64File(String fileName, String mimeType, String base64) {
            return oneShot(fileName, mimeType, base64, "save", null);
        }

        @JavascriptInterface
        public String shareBase64File(String fileName, String mimeType, String base64, String title) {
            return oneShot(fileName, mimeType, base64, "share", title);
        }

        @JavascriptInterface
        public String saveAndShareBase64File(String fileName, String mimeType, String base64, String title) {
            return oneShot(fileName, mimeType, base64, "saveAndShare", title);
        }

        private String oneShot(String fileName, String mimeType, String base64,
                               String action, String title) {
            try {
                String id = beginFile(fileName, mimeType);
                String r = appendChunk(id, base64);
                if (!r.contains("\"ok\":true")) return r;
                return finishFile(id, action, title);
            } catch (Exception e) {
                return jsonResult(false, String.valueOf(e.getMessage()));
            }
        }

        /** Start a chunked transfer; returns transfer id ("" on failure). */
        @JavascriptInterface
        public synchronized String beginFile(String fileName, String mimeType) {
            try {
                Transfer t = new Transfer();
                t.fileName = sanitizeFileName(fileName);
                t.mimeType = (mimeType == null || mimeType.isEmpty())
                        ? "application/octet-stream" : mimeType;
                t.file = new File(ShareFileProvider.sharedDir(MainActivity.this), t.fileName);
                t.out = new FileOutputStream(t.file);
                String id = UUID.randomUUID().toString();
                transfers.put(id, t);
                return id;
            } catch (Exception e) {
                toast("Export failed: " + e.getMessage());
                return "";
            }
        }

        /** Append one base64 chunk (raw base64, no data: prefix needed). */
        @JavascriptInterface
        public synchronized String appendChunk(String id, String base64Chunk) {
            Transfer t = transfers.get(id);
            if (t == null) return jsonResult(false, "Unknown transfer id");
            try {
                t.out.write(decodeBase64(base64Chunk));
                return jsonResult(true, "chunk ok");
            } catch (Exception e) {
                return jsonResult(false, String.valueOf(e.getMessage()));
            }
        }

        /** action: "save" | "share" | "saveAndShare". */
        @JavascriptInterface
        public synchronized String finishFile(String id, String action, String title) {
            Transfer t = transfers.remove(id);
            if (t == null) return jsonResult(false, "Unknown transfer id");
            try {
                t.out.close();
                String detail = t.fileName;
                if ("save".equals(action) || "saveAndShare".equals(action)) {
                    detail = saveToDownloads(t.fileName, t.mimeType, t.file);
                    toast("Saved to " + detail);
                }
                if ("share".equals(action) || "saveAndShare".equals(action)) {
                    shareFile(t.file, t.mimeType, title);
                }
                return jsonResult(true, detail);
            } catch (Exception e) {
                toast("Export failed: " + e.getMessage());
                return jsonResult(false, String.valueOf(e.getMessage()));
            }
        }

        @JavascriptInterface
        public synchronized String abortFile(String id) {
            Transfer t = transfers.remove(id);
            if (t == null) return jsonResult(false, "Unknown transfer id");
            try {
                t.out.close();
                t.file.delete();
            } catch (Exception ignored) {
            }
            return jsonResult(true, "aborted");
        }
    }
}
