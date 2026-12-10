package com.jcatsolutions.officechat;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeWebViewClient;

/**
 * When the website can't be loaded (no internet, the network blocks it, the server is restarting),
 * show our own screen instead of Android's "Webpage not available": it says what happened, retries
 * by itself (every few seconds and as soon as the network comes back), and offers "Try again" and
 * "Open in browser". It also shows the error and the phone's WebView version, to diagnose problems.
 */
class AppWebViewClient extends BridgeWebViewClient {

    /** Links on the error screen use this scheme; they never leave the app. */
    private static final String ACTION_SCHEME = "officechat-app";
    private static final long RETRY_EVERY_MS = 15_000;
    private static final int MAX_AUTO_RETRIES = 40; // about 10 minutes

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ConnectivityManager.NetworkCallback networkCallback;

    private WebView webView;
    private String failedUrl;
    private boolean showingError = false;
    private int autoRetries = 0;

    AppWebViewClient(Bridge bridge, Context context) {
        super(bridge);
        this.context = context.getApplicationContext();
    }

    @Override
    public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
        super.onReceivedError(view, request, error);
        if (!request.isForMainFrame()) return; // a single image or script failing isn't a broken app
        String url = request.getUrl().toString();
        if (!url.startsWith(Config.WEB_URL)) return; // only our own site gets the retry screen
        webView = view;
        failedUrl = url;
        showingError = true;
        showErrorScreen(view, String.valueOf(error.getDescription()), error.getErrorCode());
        scheduleRetry();
        watchNetwork();
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        if (url != null && url.startsWith(Config.WEB_URL) && showingError) {
            // Back online: stop retrying.
            showingError = false;
            autoRetries = 0;
            handler.removeCallbacksAndMessages(null);
            stopWatchingNetwork();
        }
    }

    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        if (handleAction(view, request.getUrl())) return true;
        return super.shouldOverrideUrlLoading(view, request);
    }

    @SuppressWarnings("deprecation")
    @Override
    public boolean shouldOverrideUrlLoading(WebView view, String url) {
        if (url != null && handleAction(view, Uri.parse(url))) return true;
        return super.shouldOverrideUrlLoading(view, url);
    }

    /** Buttons on the error screen. */
    private boolean handleAction(WebView view, Uri uri) {
        if (!ACTION_SCHEME.equals(uri.getScheme())) return false;
        String action = uri.getHost();
        if ("retry".equals(action)) {
            autoRetries = 0;
            retry(view);
        } else if ("browser".equals(action)) {
            try {
                Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(failedUrl != null ? failedUrl : Config.WEB_URL + "/"));
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(open);
            } catch (Exception ignored) {}
        }
        return true;
    }

    private void retry(WebView view) {
        if (view == null) return;
        handler.removeCallbacksAndMessages(null);
        view.loadUrl(failedUrl != null ? failedUrl : Config.WEB_URL + "/");
    }

    private void scheduleRetry() {
        handler.removeCallbacksAndMessages(null);
        if (autoRetries >= MAX_AUTO_RETRIES) return;
        handler.postDelayed(() -> {
            if (!showingError) return;
            autoRetries++;
            retry(webView);
        }, RETRY_EVERY_MS);
    }

    /** Retry the moment a working network appears (Wi-Fi reconnects, mobile data comes on). */
    private void watchNetwork() {
        if (networkCallback != null) return;
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return;
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                handler.postDelayed(() -> { if (showingError) retry(webView); }, 1_500);
            }
        };
        try {
            NetworkRequest req = new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build();
            cm.registerNetworkCallback(req, networkCallback);
        } catch (Exception e) {
            networkCallback = null;
        }
    }

    private void stopWatchingNetwork() {
        if (networkCallback == null) return;
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        try { if (cm != null) cm.unregisterNetworkCallback(networkCallback); } catch (Exception ignored) {}
        networkCallback = null;
    }

    /** Called when the app closes. */
    void release() {
        handler.removeCallbacksAndMessages(null);
        stopWatchingNetwork();
    }

    /** The phone's WebView (the browser engine inside the app) and its version, e.g. "Android System WebView 131.0". */
    private String webViewVersion() {
        if (Build.VERSION.SDK_INT >= 26) {
            PackageInfo p = WebView.getCurrentWebViewPackage();
            if (p != null) return p.packageName + " " + p.versionName;
        }
        return "unknown";
    }

    private void showErrorScreen(WebView view, String description, int code) {
        String detail = esc(description) + " (" + code + ") &middot; WebView " + esc(webViewVersion())
                + " &middot; Android " + Build.VERSION.RELEASE + " &middot; app " + esc(appVersion());
        String html = "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>"
                + "body{margin:0;min-height:100vh;display:flex;flex-direction:column;justify-content:center;align-items:center;"
                + "font-family:system-ui,-apple-system,Roboto,sans-serif;background:#07150f;color:#fff;text-align:center;padding:24px;box-sizing:border-box}"
                + ".ic{width:84px;height:84px;border-radius:50%;background:rgba(38,179,160,.18);display:flex;align-items:center;justify-content:center;margin-bottom:22px;"
                + "box-shadow:0 0 0 14px rgba(38,179,160,.07)}"
                + "h1{font-size:22px;margin:0 0 8px;font-weight:800}"
                + "p{margin:0 0 26px;color:rgba(255,255,255,.65);font-size:15px;line-height:1.5;max-width:320px}"
                + "a{display:block;width:100%;max-width:300px;padding:15px;border-radius:999px;text-decoration:none;font-weight:700;font-size:16px;margin-bottom:12px;box-sizing:border-box}"
                + ".p{background:linear-gradient(135deg,#26b3a0,#168575);color:#fff}"
                + ".s{border:1px solid rgba(255,255,255,.2);color:#fff}"
                + ".d{margin-top:22px;font-size:11px;color:rgba(255,255,255,.4);max-width:320px;word-break:break-word}"
                + "</style></head><body>"
                + "<div class='ic'><svg width='38' height='38' viewBox='0 0 24 24' fill='none' stroke='#5ed3c1' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'>"
                + "<path d='M12 20h.01'/><path d='M8.5 16.43a5 5 0 0 1 7 0'/><path d='M5 12.86a10 10 0 0 1 5.17-2.69'/><path d='M19 12.86a10 10 0 0 0-2-1.5'/>"
                + "<path d='M2 8.82a15 15 0 0 1 4.18-2.65'/><path d='M22 8.82a15 15 0 0 0-11.29-3.76'/><path d='m2 2 20 20'/></svg></div>"
                + "<h1>Can't reach JCAT Connect</h1>"
                + "<p>Check your internet connection. We'll keep trying and open the app as soon as it connects.</p>"
                + "<a class='p' href='" + ACTION_SCHEME + "://retry'>Try again</a>"
                + "<a class='s' href='" + ACTION_SCHEME + "://browser'>Open in browser</a>"
                + "<div class='d'>" + detail + "</div>"
                + "</body></html>";
        view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
    }

    private String appVersion() {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;").replace("\"", "&quot;");
    }
}
