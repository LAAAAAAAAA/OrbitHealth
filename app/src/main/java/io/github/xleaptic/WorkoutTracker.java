package io.github.xleaptic;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;

/** Phone step-detector tracking for an active, visible workout session. */
final class WorkoutTracker implements SensorEventListener {
    private static WorkoutTracker instance;
    static synchronized WorkoutTracker get(Context context) {
        if (instance == null) instance = new WorkoutTracker(context.getApplicationContext());
        return instance;
    }
    private final Context context; private final SensorManager manager; private final Sensor detector;
    private final WorkoutStore store; private boolean registered;
    private WorkoutTracker(Context context) {
        this.context = context; manager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        detector = manager == null ? null : manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
        store = new WorkoutStore(context);
    }
    static boolean permitted(Context context) {
        return Build.VERSION.SDK_INT < 29 || context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)
                == PackageManager.PERMISSION_GRANTED;
    }
    synchronized void restore() {
        WorkoutStore.Active active = store.active();
        boolean wanted = active != null && active.running && permitted(context) && detector != null;
        if (wanted && !registered) registered = manager.registerListener(this, detector, SensorManager.SENSOR_DELAY_NORMAL);
        else if (!wanted && registered) { manager.unregisterListener(this); registered = false; }
    }
    synchronized void stop() { if (registered) { manager.unregisterListener(this); registered = false; } }
    boolean available() { return detector != null; }
    @Override public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_STEP_DETECTOR) store.addStep();
    }
    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}
