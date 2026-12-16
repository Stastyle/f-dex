package com.stastyle.fdex;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Process;

import java.lang.reflect.Method;

/**
 * A Context for code that runs outside any app, as the shell user, inside the Shizuku user
 * service. It identifies itself as {@code com.android.shell} / uid 2000, so DisplayManager sends
 * the shell package with createVirtualDisplay and the shell's ADD_TRUSTED_DISPLAY grant applies.
 */
final class ShellContext extends ContextWrapper {

    static final String PACKAGE_NAME = "com.android.shell";

    private ShellContext(Context base) {
        super(base);
    }

    /** Wraps the context Shizuku hands to a user service (API 13+). */
    static ShellContext wrap(Context base) {
        return base instanceof ShellContext ? (ShellContext) base : new ShellContext(base);
    }

    /**
     * Builds the system context itself (older Shizuku passes none). systemMain() fully attaches
     * the ActivityThread; a bare one makes Samsung's CompatSandbox hit a null Configuration.
     */
    static ShellContext create() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Method main = at.getDeclaredMethod("systemMain");
        main.setAccessible(true);
        Object thread = main.invoke(null);
        Method getSystemContext = at.getDeclaredMethod("getSystemContext");
        getSystemContext.setAccessible(true);
        return new ShellContext((Context) getSystemContext.invoke(thread));
    }

    @Override
    public String getPackageName() {
        return PACKAGE_NAME;
    }

    @Override
    public String getOpPackageName() {
        return PACKAGE_NAME;
    }

    @Override
    public AttributionSource getAttributionSource() {
        return new AttributionSource.Builder(Process.SHELL_UID).setPackageName(PACKAGE_NAME).build();
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    /** Android 14+ asks contexts for their device id. */
    @Override
    public int getDeviceId() {
        return 0;
    }
}
