package com.simplecityapps.releasesmoke.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.media.browse.MediaBrowser;
import android.os.Bundle;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Binds an app's media browser service from outside its process, as Android Auto does: connect, load the root's
 * children, load each of those, then stay bound for holdMs. Reports "smoke=OK ..." or "smoke=FAIL ...".
 */
public final class BrowseProbe extends Instrumentation {
    private static final long STEP_TIMEOUT_S = 20;

    private Bundle args;
    private volatile String lost;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        args = arguments;
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            result.putString("smoke", "OK " + browse());
        } catch (Throwable t) {
            result.putString("smoke", "FAIL " + t.getMessage());
        }
        finish(Activity.RESULT_OK, result);
    }

    private String browse() throws Exception {
        ComponentName service = new ComponentName(args.getString("app"), args.getString("service"));
        long holdMs = Long.parseLong(args.getString("holdMs"));
        long started = SystemClock.elapsedRealtime();

        CompletableFuture<Void> connected = new CompletableFuture<>();
        MediaBrowser[] browser = new MediaBrowser[1];
        runOnMainSync(() -> {
            browser[0] = new MediaBrowser(getContext(), service, new MediaBrowser.ConnectionCallback() {
                @Override
                public void onConnected() {
                    connected.complete(null);
                }

                @Override
                public void onConnectionFailed() {
                    connected.completeExceptionally(new IllegalStateException("connection failed"));
                }

                @Override
                public void onConnectionSuspended() {
                    lost = "connection suspended (service process died)";
                }
            }, null);
            browser[0].connect();
        });
        await(connected, "connect");

        String root = browser[0].getRoot();
        if (root == null || root.isEmpty()) throw new IllegalStateException("no root");
        // The app serves untrusted callers (this probe is not Android Auto or the system) only EMPTY_ROOT; reaching it
        // proves the service started and answered.
        if ("EMPTY_ROOT".equals(root)) {
            Thread.sleep(Math.max(0, holdMs - (SystemClock.elapsedRealtime() - started)));
            if (lost != null) throw new IllegalStateException(lost);
            runOnMainSync(browser[0]::disconnect);
            return "root=EMPTY_ROOT (untrusted caller)";
        }
        List<MediaBrowser.MediaItem> sections = children(browser[0], root);
        if (sections.isEmpty()) throw new IllegalStateException("root " + root + " has no children");

        List<String> loaded = new ArrayList<>();
        for (MediaBrowser.MediaItem section : sections) {
            if (!section.isBrowsable()) continue;
            // A fresh install has nothing in most sections, so only the load itself has to succeed.
            loaded.add(section.getMediaId() + ":" + children(browser[0], section.getMediaId()).size());
        }

        Thread.sleep(Math.max(0, holdMs - (SystemClock.elapsedRealtime() - started)));
        if (lost != null) throw new IllegalStateException(lost);
        runOnMainSync(browser[0]::disconnect);
        return "root=" + root + " children=" + sections.size() + " sections=" + loaded;
    }

    private List<MediaBrowser.MediaItem> children(MediaBrowser browser, String parentId) throws Exception {
        CompletableFuture<List<MediaBrowser.MediaItem>> loaded = new CompletableFuture<>();
        runOnMainSync(() -> browser.subscribe(parentId, new MediaBrowser.SubscriptionCallback() {
            @Override
            public void onChildrenLoaded(String id, List<MediaBrowser.MediaItem> items) {
                loaded.complete(items);
            }

            @Override
            public void onError(String id) {
                loaded.completeExceptionally(new IllegalStateException("browse error for " + id));
            }
        }));
        return await(loaded, "children of " + parentId);
    }

    private <T> T await(CompletableFuture<T> future, String step) {
        try {
            return future.get(STEP_TIMEOUT_S, TimeUnit.SECONDS);
        } catch (Exception e) {
            String why = lost != null ? lost : e.getCause() != null ? e.getCause().getMessage() : "timed out";
            throw new IllegalStateException(step + ": " + why);
        }
    }
}
