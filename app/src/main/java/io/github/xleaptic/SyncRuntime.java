package io.github.xleaptic;

import android.content.Context;

import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.xleaptic.protocol.Sample;

final class SyncRuntime {
    private static SyncRuntime instance;

    final RingStore db;
    final SyncSettings settings;
    final ExecutorService storage = Executors.newSingleThreadExecutor();
    final ExecutorService health = Executors.newSingleThreadExecutor();
    final ExecutorService network = Executors.newSingleThreadExecutor();

    private SyncRuntime(Context context) {
        db = new RingStore(context);
        settings = new SyncSettings(context);
    }

    static synchronized SyncRuntime get(Context context) {
        if (instance == null) instance = new SyncRuntime(context.getApplicationContext());
        return instance;
    }

    void save(Context context, String ring, List<Sample> samples, ZoneId zone, boolean complete) {
        db.save(ring, samples, zone, settings.targets(ring));
        settings.collected(ring, complete, !samples.isEmpty());
        SyncJobs.requestExports(context, settings, ring);
    }
}
