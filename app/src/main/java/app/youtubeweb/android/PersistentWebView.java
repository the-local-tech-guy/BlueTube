package app.youtubeweb.android;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.webkit.WebView;

/**
 * PersistentWebView is a specialized WebView that bypasses standard visibility 
 * and focus checks. By "lying" to the superclass about its visibility and focus state, 
 * it prevents Chromium from pausing JavaScript execution, rendering, and media 
 * playback when the app is backgrounded or the screen is turned off.
 */
public class PersistentWebView extends WebView {
    private boolean isPersistentMode = true; // When true, visibility changes are ignored

    public PersistentWebView(Context context) {
        super(context);
    }

    public PersistentWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public PersistentWebView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    /**
     * Enable or disable persistent mode.
     */
    public void setPersistentMode(boolean enabled) {
        this.isPersistentMode = enabled;
    }

    /**
     * Overridden to report the view as VISIBLE even when the window visibility changes.
     */
    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        if (isPersistentMode && visibility != View.VISIBLE) {
            // Force report as VISIBLE to keep internal engines running
            super.onWindowVisibilityChanged(View.VISIBLE);
        } else {
            super.onWindowVisibilityChanged(visibility);
        }
    }

    /**
     * Overridden to report the view as FOCUSED even when window focus is lost.
     */
    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        if (isPersistentMode && !hasWindowFocus) {
            // Force report as FOCUSED
            super.onWindowFocusChanged(true);
        } else {
            super.onWindowFocusChanged(hasWindowFocus);
        }
    }

    /**
     * Overridden to ignore visibility changes of the view itself.
     */
    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        if (isPersistentMode && visibility != View.VISIBLE) {
            super.onVisibilityChanged(changedView, View.VISIBLE);
        } else {
            super.onVisibilityChanged(changedView, visibility);
        }
    }
}
