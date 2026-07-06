package app.youtubeweb.android;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.content.pm.ActivityInfo;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.app.PictureInPictureParams;
import android.app.PendingIntent;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Rational;
import java.util.ArrayList;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.graphics.Color;
import android.net.Uri;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.graphics.Insets;

/**
 * MainActivity is the primary entry point for BlueTube.
 * It manages a WebView to display YouTube, handles background playback, 
 * Picture-in-Picture (PiP) mode, and custom theme injection.
 */
public class MainActivity extends AppCompatActivity {

    private PersistentWebView webView;               // Custom WebView that ignores visibility changes to keep playing
    private FrameLayout fullscreenContainer;        // Container for full-screen video elements (WebChromeClient)
    private View customView;                        // Holds the current full-screen view (e.g., video player)
    private WebChromeClient.CustomViewCallback customViewCallback;
    private static final int REQUEST_PERMISSION_CODE = 123;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;         // Keeps the CPU running during playback
    private boolean isVideoPlaying = false;         // Tracks playback state for PiP actions
    private boolean currentPiPState = false;        // Tracks if we are currently in PiP mode

    // Constants for Picture-in-Picture media controls
    private static final String ACTION_MEDIA_CONTROL = "media_control";
    private static final String EXTRA_CONTROL_TYPE = "control_type";
    private static final int CONTROL_TYPE_PLAY = 1;
    private static final int CONTROL_TYPE_PAUSE = 2;

    /**
     * Listens for screen off events to ensure the WebView stays active and keeps playing.
     */
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                if (webView != null) {
                    // Re-activate WebView timers and trigger JS play logic after a small delay
                    webView.postDelayed(() -> {
                        webView.onResume();
                        webView.resumeTimers();
                        webView.evaluateJavascript("javascript:(function(){ " +
                                "window.isAppForeground = false; " +
                                "var v = document.querySelector('video'); " +
                                "if(v && v.paused) v.play(); " +
                                "if(window.silentAudio) window.silentAudio.play().catch(function(){}); " +
                                "})();", null);
                    }, 500);

                    // Periodically ping the WebView while screen is off to prevent process suspension
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                            if (pm != null && !pm.isInteractive() && webView != null) {
                                webView.onResume();
                                webView.resumeTimers();
                                mainHandler.postDelayed(this, 10000);
                            }
                        }
                    }, 10000);
                }
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                if (!isAppInForeground) {
                    webView.evaluateJavascript("javascript:window.isAppForeground = false;", null);
                }
            }
        }
    };

    /**
     * Listens for PiP media control actions (Play/Pause) sent from the notification/system.
     */
    private final BroadcastReceiver pipReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION_MEDIA_CONTROL.equals(intent.getAction())) {
                return;
            }

            int controlType = intent.getIntExtra(EXTRA_CONTROL_TYPE, 0);
            if (controlType == CONTROL_TYPE_PLAY) {
                webView.evaluateJavascript("javascript:(function(){ " +
                        "window.allowManualPause = false; " +
                        "var v = document.querySelector('video') || document.getElementsByTagName('video')[0]; " +
                        "if(v) v.play(); " +
                        "})();", null);
            } else if (controlType == CONTROL_TYPE_PAUSE) {
                webView.evaluateJavascript("javascript:(function(){ " +
                        "window.allowManualPause = true; " +
                        "var v = document.querySelector('video') || document.getElementsByTagName('video')[0]; " +
                        "if(v) v.pause(); " +
                        "})();", null);
            }
        }
    };

    private boolean isAppInForeground = true;

    /**
     * JavascriptInterface class to receive calls from the WebView.
     */
    private class AppInterface {
        @android.webkit.JavascriptInterface
        public void onVideoStateChanged(final boolean playing) {
            runOnUiThread(() -> {
                isVideoPlaying = playing;
                // Manage WakeLock based on video playback
                if (playing) {
                    if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
                } else {
                    if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                }
                // Update system PiP controls when state changes
                if (isInPictureInPictureMode()) {
                    updatePiPParams();
                }
            });
        }

        @android.webkit.JavascriptInterface
        public void showAboutPage() {
            runOnUiThread(() -> {
                new androidx.appcompat.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("About BlueTube")
                        .setMessage("BlueTube v0.08\n\nDeveloped by the-local-tech-guy\n\nThis app provides an enhanced YouTube experience with background playback and custom themes.")
                        .setPositiveButton("OK", null)
                        .show();
            });
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.Theme_CustomApp);
        super.onCreate(savedInstanceState);
        
        // Customize status and navigation bar colors
        getWindow().setStatusBarColor(Color.parseColor("#0084FF"));
        getWindow().setNavigationBarColor(Color.parseColor("#0084FF"));

        setContentView(R.layout.activity_main);

        checkNotificationPermission();

        // Initialize WebView with custom settings
        webView = findViewById(R.id.webview);
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.addJavascriptInterface(new AppInterface(), "AppInterface");
        webView.setBackgroundColor(Color.BLACK);
        
        fullscreenContainer = findViewById(R.id.fullscreen_container);
        fullscreenContainer.setLayerType(View.LAYER_TYPE_HARDWARE, null);

        View topBanner = findViewById(R.id.top_banner);

        // Handle window insets for immersive layout and top banner positioning
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main_layout), (v, insets) -> {
            if (isInPictureInPictureMode()) {
                topBanner.setVisibility(View.GONE);
                return insets;
            }

            topBanner.setVisibility(View.VISIBLE);
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            
            ViewGroup.LayoutParams params = topBanner.getLayoutParams();
            params.height = systemBars.top;
            topBanner.setLayoutParams(params);

            v.setPadding(0, 0, 0, systemBars.bottom);

            return WindowInsetsCompat.CONSUMED;
        });

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BlueTube::ActivityWakeLock");
        }
        
        // Configure WebView settings for optimal YouTube playback
        WebSettings webSettings = webView.getSettings();
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setAllowFileAccess(true);
        webSettings.setAllowContentAccess(true);
        webSettings.setMediaPlaybackRequiresUserGesture(false); // Allow autoplay
        webSettings.setLoadWithOverviewMode(true);
        webSettings.setUseWideViewPort(true);
        webSettings.setSupportZoom(true);
        webSettings.setBuiltInZoomControls(true);
        webSettings.setDisplayZoomControls(false);
        webSettings.setJavaScriptCanOpenWindowsAutomatically(true);
        webSettings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        webSettings.setCacheMode(WebSettings.LOAD_DEFAULT);
        webSettings.setOffscreenPreRaster(true);
        webSettings.setSafeBrowsingEnabled(false);

        // Set a modern mobile User Agent
        webSettings.setUserAgentString("Mozilla/5.0 (Linux; Android 13; SM-S901B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/112.0.0.0 Mobile Safari/537.36");

        // WebChromeClient handles full-screen video requests
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    onHideCustomView();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                fullscreenContainer.addView(customView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                fullscreenContainer.setVisibility(View.VISIBLE);
                webView.setVisibility(View.GONE);
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }

            @Override
            public void onHideCustomView() {
                if (customView == null) return;
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
                fullscreenContainer.setVisibility(View.GONE);
                fullscreenContainer.removeView(customView);
                customView = null;
                customViewCallback.onCustomViewHidden();
                webView.setVisibility(View.VISIBLE);
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
        });

        // WebViewClient handles page navigation and script injection
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                applyBlueLogoTheme();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                injectBackgroundPlaybackScript();
                webView.evaluateJavascript("javascript:window.isAppInPiP = " + isInPictureInPictureMode() + ";", null);
                applyBlueLogoTheme();
                updatePiPParams();
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                String url = request.getUrl().toString();
                // Ensure internal YouTube links stay in app, external links open in browser
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    if (url.contains("youtube.com")) {
                        return false;
                    }
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        startActivity(intent);
                        return true;
                    } catch (Exception e) {
                        return false;
                    }
                }
                return false;
            }
        });
        webView.loadUrl("https://www.youtube.com");

        // Register receivers for PiP and screen state
        IntentFilter pipFilter = new IntentFilter(ACTION_MEDIA_CONTROL);
        ContextCompat.registerReceiver(this, pipReceiver, pipFilter, ContextCompat.RECEIVER_NOT_EXPORTED);

        IntentFilter screenFilter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        ContextCompat.registerReceiver(this, screenReceiver, screenFilter, ContextCompat.RECEIVER_EXPORTED);

        // Custom back button handling
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (customView != null) {
                    webView.getWebChromeClient().onHideCustomView();
                } else if (webView.canGoBack()) {
                    webView.goBack();
                } else {
                    moveTaskToBack(true); // Don't kill the app, just minimize
                }
            }
        });
    }

    private void checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_PERMISSION_CODE);
            }
        }
    }

    /**
     * Injects a complex JavaScript script into the YouTube page to:
     * 1. Bypass visibility checks (keep video playing when app is hidden).
     * 2. Override HTMLMediaElement.pause to prevent YouTube from pausing the video.
     * 3. Set up a heartbeat interval to monitor video state and recover from stalls.
     * 4. Use a silent audio track to keep the audio session active.
     */
    private void injectBackgroundPlaybackScript() {
        String script = "javascript:(function() { " +
                "  if (window.bgPlaybackInjected) return; " +
                "  window.bgPlaybackInjected = true; " +
                "  var block = function(e) { if (!window.isAppForeground && !window.isAppInPiP) { e.stopImmediatePropagation(); e.stopPropagation(); } }; " +
                "  Object.defineProperty(document, 'visibilityState', {get: function() { return 'visible'; }, configurable: true}); " +
                "  Object.defineProperty(document, 'webkitVisibilityState', {get: function() { return 'visible'; }, configurable: true}); " +
                "  Object.defineProperty(document, 'hidden', {get: function() { return false; }, configurable: true}); " +
                "  Object.defineProperty(document, 'webkitHidden', {get: function() { return false; }, configurable: true}); " +
                "  Object.defineProperty(document, 'hasFocus', {value: function() { return true; }, configurable: true}); " +
                "  document.addEventListener('visibilitychange', block, true); " +
                "  document.addEventListener('webkitvisibilitychange', block, true); " +
                "  window.addEventListener('visibilitychange', block, true); " +
                "  window.addEventListener('webkitvisibilitychange', block, true); " +
                "  window.addEventListener('blur', block, true); " +
                "  window.addEventListener('focus', block, true); " +
                "  " +
                "  window.isAppInPiP = (typeof window.isAppInPiP === 'undefined') ? false : window.isAppInPiP; " +
                "  window.isAppForeground = true; " +
                "  window.allowManualPause = false; " +
                "  window.isTransitioning = false; " +
                "  " +
                "  var tryPlay = function(v) { " +
                "    if (!v) v = document.querySelector('video'); " +
                "    if (!v) return; " +
                "    var p = document.getElementById('movie_player'); " +
                "    if (p) { " +
                "       if (p.playVideo) p.playVideo(); " +
                "       if (p.getPlayerState && p.getPlayerState() === 2) p.playVideo(); " +
                "    } " +
                "    v.play().catch(function(){}); " +
                "  }; " +
                "  " +
                "  if (!HTMLMediaElement.prototype._origPause) { " +
                "    HTMLMediaElement.prototype._origPause = HTMLMediaElement.prototype.pause; " +
                "    HTMLMediaElement.prototype.pause = function() { " +
                "      if ((!window.isAppForeground || window.isAppInPiP) && !window.allowManualPause) { " +
                "        return; " +
                "      } " +
                "      return this._origPause.apply(this, arguments); " +
                "    }; " +
                "  } " +
                "  var notifyState = function() { " +
                "    var v = document.querySelector('video') || document.getElementsByTagName('video')[0]; " +
                "    if (v) AppInterface.onVideoStateChanged(!v.paused); " +
                "  }; " +
                "  var setupVideo = function(v) { " +
                "    if (v._notified) return; " +
                "    v.addEventListener('play', function() { " +
                "      if (!window.isTransitioning) window.allowManualPause = false; " +
                "      if (window.silentAudio) window.silentAudio.play().catch(function(){}); " +
                "      notifyState(); " +
                "    }); " +
                "    v.addEventListener('pause', function() { " +
                "       if (window.isAppForeground && !window.isAppInPiP && !window.isTransitioning) { " +
                "           window.allowManualPause = true; " +
                "       } " +
                "       if ((!window.isAppForeground || window.isAppInPiP) && !window.allowManualPause) { " +
                "           setTimeout(function() { tryPlay(v); }, 100); " +
                "       } " +
                "       notifyState(); " +
                "    }); " +
                "    v.addEventListener('playing', function() { window.stuckCount = 0; window.bufferStuckCount = 0; notifyState(); }); " +
                "    v.addEventListener('waiting', function() { " +
                "      if (!window.allowManualPause) { " +
                "        setTimeout(function(){ if(v.paused || v.readyState < 2) tryPlay(v); }, 500); " +
                "      } " +
                "    }); " +
                "    v._notified = true; " +
                "    notifyState(); " +
                "  }; " +
                "  " +
                "  if (!window.silentAudio) { " +
                "    window.silentAudio = new Audio('data:audio/wav;base64,UklGRigAAABXQVZFZm10IBAAAAABAAEARKwAAIhYAQACABAAZGF0YQQAAAAAAA=='); " +
                "    window.silentAudio.loop = true; " +
                "  } " +
                "  " +
                "  setInterval(function() { " +
                "    document.querySelectorAll('video').forEach(setupVideo); " +
                "    var v = document.querySelector('video'); " +
                "    if (!v) return; " +
                "    if ((!window.isAppForeground || window.isAppInPiP || window.isTransitioning) && !window.allowManualPause) { " +
                "      if (v.paused) { tryPlay(v); if (window.silentAudio && window.silentAudio.paused) window.silentAudio.play().catch(function(){}); } " +
                "    } " +
                "    if (!v.paused && !window.allowManualPause) { " +
                "      var curTime = v.currentTime; " +
                "      if (window.lastVTime === curTime && !v.seeking) { " +
                "        window.stuckCount = (window.stuckCount || 0) + 1; " +
                "        if (window.stuckCount > 3) { " +
                "          v.currentTime += 0.05; " +
                "          window.stuckCount = 0; " +
                "        } " +
                "      } else { " +
                "        window.lastVTime = curTime; " +
                "        window.stuckCount = 0; " +
                "      } " +
                "      if (v.readyState < 3) { " +
                "        window.bufferStuckCount = (window.bufferStuckCount || 0) + 1; " +
                "        if (window.bufferStuckCount > 4) { " +
                "           var p = document.getElementById('movie_player'); " +
                "           if(p && p.playVideo) { p.pauseVideo(); setTimeout(function(){ p.playVideo(); }, 50); } " +
                "           else { v.pause(); setTimeout(function(){ v.play(); }, 50); } " +
                "           window.bufferStuckCount = 0; " +
                "        } " +
                "      } else { " +
                "        window.bufferStuckCount = 0; " +
                "      } " +
                "    } " +
                "  }, 1000); " +
                "})()";
        webView.evaluateJavascript(script, null);
    }

    /**
     * Injects CSS and JS to replace the YouTube logo with "BlueTube" 
     * and apply a blue color scheme. It also hides several "Open App" prompts.
     */
    private void applyBlueLogoTheme() {
        String css = ":root { --yt-spec-brand-red: #2196F3 !important; --yt-brand-color: #2196F3 !important; --yt-spec-static-brand-red: #2196F3 !important; } " +
                     "svg path[fill^='#F'], svg path[fill^='#f'], [fill='red'], [fill='#f00'], [fill='#FF0000'] { fill: #2196F3 !important; } " +
                     "#logo-icon, .ytd-logo, .ytm-logo, yt-icon, .logo-icon { color: #2196F3 !important; } " +
                     "body, html { padding: 0 !important; margin: 0 !important; width: 100% !important; height: 100% !important; } " +
                     "ytm-feed-filter-chip-bar-renderer, .ytm-feed-filter-chip-bar-renderer, ytm-search-suggestions-renderer, .ytm-search-suggestions-renderer, ytm-browse-header-renderer, ytm-chip-cloud-renderer { display: none !important; } " +
                     ".ytm-mobile-topbar-renderer { margin-bottom: 0 !important; border-bottom: none !important; box-shadow: none !important; padding-bottom: 0 !important; } " +
                     ".ytm-app-header-renderer { margin-bottom: 0 !important; border-bottom: none !important; height: auto !important; } " +
                     "body[data-page-type='home'] .ytm-app-header-renderer { display: none !important; } " +
                     "ytm-header-bar { margin-bottom: 0 !important; } " +
                     "body[data-page-type='home'] ytm-browse, body[data-page-type='home'] .ytm-home-page-renderer, body[data-page-type='home'] #content { margin-top: -56px !important; padding-top: 0 !important; } " +
                     ".ytm-home-page-renderer ytm-item-section-renderer { margin-top: 0 !important; } " +
                     "#bluetube-text { font-family: sans-serif; letter-spacing: -0.5px; } " +
                     ".ytm-open-app-button, ytm-promoted-sparkles-web-renderer, ytm-upsell-dialog-renderer, yt-mealbar-promo-renderer, .ytp-app-upsell-overlay, ytm-ad-slot-renderer, .topbar-header-content .ytm-open-app-button, .header-bar .ytm-open-app-button, [aria-label='Open App'], .ytm-app-header-endpoint, .ytm-mobile-topbar-renderer .ytm-open-app-button { display: none !important; }";

        String script = "javascript:(function() { " +
                "  var style = document.getElementById('custom-theme'); " +
                "  if (!style) { " +
                "    style = document.createElement('style'); " +
                "    style.id = 'custom-theme'; " +
                "    (document.head || document.documentElement).appendChild(style); " +
                "  } " +
                "  style.textContent = '" + css.replace("'", "\\'") + "'; " +
                "  var fix = function() { " +
                "    var content = document.getElementById('content') || document.querySelector('ytm-browse'); " +
                "    if (window.location.pathname === '/' || window.location.pathname === '/index.html') { " +
                "      if (content && content.style.marginTop !== '-56px') { " +
                "        content.style.marginTop = '-56px'; " +
                "      } " +
                "    } else { " +
                "      if (content && content.style.marginTop === '-56px') { " +
                "        content.style.marginTop = '0'; " +
                "      } " +
                "    } " +
                "    var logo = document.querySelector('a#logo, a#logo-container, .ytm-mobile-topbar-logo, [aria-label=\"YouTube Home\"]'); " +
                "    if (logo && !document.getElementById('bluetube-text')) { " +
                "      var span = document.createElement('span'); " +
                "      span.id = 'bluetube-text'; " +
                "      span.style.fontSize = '20px'; " +
                "      span.style.fontWeight = 'bold'; " +
                "      span.style.paddingLeft = '10px'; " +
                "      span.style.display = 'flex'; " +
                "      span.style.alignItems = 'center'; " +
                "      span.style.height = '100%'; " +
                "      var blueSpan = document.createElement('span'); " +
                "      blueSpan.textContent = 'Blue'; " +
                "      blueSpan.style.color = '#2196F3'; " +
                "      var tubeSpan = document.createElement('span'); " +
                "      tubeSpan.textContent = 'Tube'; " +
                "      tubeSpan.style.color = 'white'; " +
                "      span.appendChild(blueSpan); " +
                "      span.appendChild(tubeSpan); " +
                "      while (logo.firstChild) logo.removeChild(logo.firstChild); " +
                "      logo.appendChild(span); " +
                "    } " +
                "  }; " +
                "  fix(); " +
                "  if (!window.btInterval) window.btInterval = setInterval(fix, 4000); " +
                "})()";
        webView.evaluateJavascript(script, null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        isAppInForeground = false;
        
        boolean isInPiP = isInPictureInPictureMode();
        webView.evaluateJavascript("javascript:window.isAppForeground = false; window.isAppInPiP = " + isInPiP + ";", null);

        // Crucial: Inform the WebView it's still "active" and start foreground service to prevent app kill
        webView.setNetworkAvailable(true);
        webView.onResume();
        webView.resumeTimers();
        startBackgroundService();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!isFinishing()) {
            webView.setNetworkAvailable(true);
            webView.onResume();
            webView.resumeTimers();

            // Periodic heartbeat to keep WebView process alive when app is stopped (e.g. screen off)
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isAppInForeground && webView != null) {
                        webView.onResume();
                        webView.resumeTimers();
                        mainHandler.postDelayed(this, 10000);
                    }
                }
            }, 10000);

            // Force play video just in case it paused during transition
            webView.evaluateJavascript("javascript:(function(){ var v = document.querySelector('video'); if(v) v.play(); })();", null);
        }
    }

    @Override
    protected void onUserLeaveHint() {
        // Trigger PiP mode when user presses home button while watching a video
        String url = webView.getUrl();
        if (url != null && (url.contains("watch") || url.contains("shorts") || customView != null)) {
            enterPiPMode();
        }
        super.onUserLeaveHint();
    }

    /**
     * Updates the Picture-in-Picture window parameters, including aspect ratio 
     * and the Play/Pause action button.
     */
    private void updatePiPParams() {
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder();
        builder.setAspectRatio(new Rational(16, 9));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(true);
        }
        ArrayList<RemoteAction> actions = new ArrayList<>();
        Intent intent = new Intent(ACTION_MEDIA_CONTROL).setPackage(getPackageName())
                .putExtra(EXTRA_CONTROL_TYPE, isVideoPlaying ? CONTROL_TYPE_PAUSE : CONTROL_TYPE_PLAY);
        
        int requestCode = isVideoPlaying ? CONTROL_TYPE_PAUSE : CONTROL_TYPE_PLAY;
        PendingIntent pi = PendingIntent.getBroadcast(this, requestCode, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        
        String label = isVideoPlaying ? "Pause" : "Play";
        int iconRes = isVideoPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;
        
        actions.add(new RemoteAction(Icon.createWithResource(this, iconRes), label, label, pi));
        builder.setActions(actions);
        setPictureInPictureParams(builder.build());
    }

    private void enterPiPMode() {
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder();
        builder.setAspectRatio(new Rational(16, 9));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setAutoEnterEnabled(true);
        enterPictureInPictureMode(builder.build());
    }

    /**
     * Injects CSS to hide UI elements and make the video fill the entire PiP window.
     */
    private void injectPiPCSS(boolean isInPiP) {
        String script = "javascript:(function() { " +
                "  var style = document.getElementById('pip-style'); " +
                "  if (!style) { " +
                "    style = document.createElement('style'); " +
                "    style.id = 'pip-style'; " +
                "    (document.head || document.documentElement).appendChild(style); " +
                "  } " +
                "  if (" + isInPiP + ") { " +
                "    style.textContent = 'html, body { background: #000 !important; overflow: hidden !important; } " +
                "      video { position: fixed !important; top: 0 !important; left: 0 !important; width: 100% !important; height: 100% !important; z-index: 2147483647 !important; background: #000 !important; object-fit: contain !important; } " +
                "      #movie_player, .player-container, .ytm-video-player-container { position: fixed !important; top: 0 !important; left: 0 !important; width: 100% !important; height: 100% !important; z-index: 2147483646 !important; } " +
                "      header, footer, #masthead-container, #ytm-navigation-bar, .pivot-bar-renderer, #bottom-navigation, .ytm-pivots-bar-renderer, #page-manager, ytm-browse, .ytm-browse, .ytm-home-page-renderer { visibility: hidden !important; pointer-events: none !important; } " +
                "      video, #movie_player, .player-container, .ytm-video-player-container, video * { visibility: visible !important; }'; " +
                "    window.scrollTo(0,0); " +
                "  } else { " +
                "    style.textContent = ''; " +
                "  } " +
                "  window.dispatchEvent(new Event('resize')); " +
                "})()";
        webView.evaluateJavascript(script, null);
    }

    /**
     * Handles the transition between normal and PiP mode, adjusting UI layouts accordingly.
     */
    @Override
    public void onPictureInPictureModeChanged(boolean isInPiP, @androidx.annotation.NonNull Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPiP, newConfig);
        if (isInPiP == currentPiPState) return;
        currentPiPState = isInPiP;

        webView.evaluateJavascript("javascript:(function() { " +
                "window.isTransitioning = true; " +
                "window.isAppInPiP = " + isInPiP + "; " +
                "window.isAppForeground = " + (!isInPiP) + "; " +
                "})();", null);

        if (isInPiP) {
            isAppInForeground = false;
            // Stop UI-related intervals
            webView.evaluateJavascript("javascript:(function(){ " +
                    "if(window.btInterval) { clearInterval(window.btInterval); window.btInterval = null; } " +
                    "})();", null);
            findViewById(R.id.main_layout).setPadding(0, 0, 0, 0);
            findViewById(R.id.top_banner).setVisibility(View.GONE);
            
            // Adjust layouts for PiP (Full screen container vs WebView)
            if (customView != null) {
                webView.setVisibility(View.GONE);
                fullscreenContainer.setVisibility(View.VISIBLE);
                androidx.constraintlayout.widget.ConstraintLayout.LayoutParams params = (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) fullscreenContainer.getLayoutParams();
                params.topMargin = params.bottomMargin = params.leftMargin = params.rightMargin = 0;
                params.bottomToBottom = params.topToTop = params.leftToLeft = params.rightToRight = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
                fullscreenContainer.setLayoutParams(params);
            } else {
                webView.setVisibility(View.VISIBLE);
                fullscreenContainer.setVisibility(View.GONE);
                androidx.constraintlayout.widget.ConstraintLayout.LayoutParams params = (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) webView.getLayoutParams();
                params.topMargin = params.bottomMargin = params.leftMargin = params.rightMargin = 0;
                params.bottomToTop = -1;
                params.bottomToBottom = params.topToTop = params.leftToLeft = params.rightToRight = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
                webView.setLayoutParams(params);
                injectPiPCSS(true);
            }
            mainHandler.postDelayed(() -> {
                webView.evaluateJavascript("javascript:window.isTransitioning = false;", null);
            }, 1000);
        } else {
            // Restore UI when returning from PiP
            isAppInForeground = true;
            if (webView != null) {
                webView.setNetworkAvailable(true);
                webView.onResume();
                webView.resumeTimers();
                webView.requestFocus();
            }
            injectPiPCSS(false);
            applyBlueLogoTheme();
            findViewById(R.id.top_banner).setVisibility(View.VISIBLE);

            if (customView == null) {
                webView.setVisibility(View.VISIBLE);
                fullscreenContainer.setVisibility(View.GONE);
                androidx.constraintlayout.widget.ConstraintLayout.LayoutParams params = (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) webView.getLayoutParams();
                params.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
                params.bottomToTop = -1;
                params.leftToLeft = params.rightToRight = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
                params.topToBottom = R.id.top_banner;
                params.topToTop = -1;
                webView.setLayoutParams(params);
                webView.requestLayout();
                ViewCompat.requestApplyInsets(findViewById(android.R.id.content));
            } else {
                webView.setVisibility(View.GONE);
                fullscreenContainer.setVisibility(View.VISIBLE);
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }

            mainHandler.postDelayed(() -> {
                if (webView != null) {
                    webView.evaluateJavascript("javascript:(function(){ " +
                            "window.isTransitioning = false; " +
                            "window.dispatchEvent(new Event('resize')); " +
                            "var v = document.querySelector('video'); " +
                            "var p = document.getElementById('movie_player'); " +
                            "if(!window.allowManualPause) { " +
                            "  if(p && p.playVideo) { p.pauseVideo(); setTimeout(function(){ p.playVideo(); }, 100); } " +
                            "  else if(v) { v.pause(); setTimeout(function(){ v.play(); }, 100); } " +
                            "} " +
                            "})();", null);
                }
            }, 400);

            mainHandler.postDelayed(() -> {
                if (webView != null) {
                    webView.evaluateJavascript("javascript:window.dispatchEvent(new Event('resize'));", null);
                    webView.invalidate();
                }
            }, 1000);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        isAppInForeground = true;
        if (webView != null) {
            webView.onResume();
            webView.resumeTimers();
            webView.evaluateJavascript("javascript:(function() { " +
                    "window.isAppForeground = true; " +
                    "window.isAppInPiP = false; " +
                    "var v = document.querySelector('video'); " +
                    "if(v && !window.allowManualPause) { if(v.paused) v.play(); } " +
                    "})();", null);
        }
        stopBackgroundService();
    }

    @Override
    protected void onDestroy() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        unregisterReceiver(pipReceiver);
        unregisterReceiver(screenReceiver);
        stopBackgroundService();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }

    private void startBackgroundService() {
        ContextCompat.startForegroundService(this, new Intent(this, BackgroundPlaybackService.class));
    }

    private void stopBackgroundService() {
        stopService(new Intent(this, BackgroundPlaybackService.class));
    }
}
