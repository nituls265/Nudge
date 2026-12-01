package dev.nudge.guardsim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.view.accessibility.AccessibilityManager;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.robolectric.Shadows.shadowOf;

/** Checks that the stand-in bank blocks the way the real ones do. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GuardActivityTest {

    private AccessibilityServiceInfo service(String label, boolean system) {
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = "com.example." + label.replace(' ', '.').toLowerCase();
        app.nonLocalizedLabel = label;
        app.flags = system ? ApplicationInfo.FLAG_SYSTEM : 0;
        ServiceInfo si = new ServiceInfo();
        si.applicationInfo = app;
        si.packageName = app.packageName;
        si.name = "Svc";
        ResolveInfo ri = new ResolveInfo();
        ri.serviceInfo = si;
        AccessibilityServiceInfo info = new AccessibilityServiceInfo();
        ReflectionHelpers.setField(info, "mResolveInfo", ri);
        return info;
    }

    private void enable(AccessibilityServiceInfo... services) {
        AccessibilityManager am = (AccessibilityManager) ApplicationProvider.getApplicationContext()
                .getSystemService(android.content.Context.ACCESSIBILITY_SERVICE);
        List<AccessibilityServiceInfo> list = new ArrayList<>();
        Collections.addAll(list, services);
        shadowOf(am).setEnabledAccessibilityServiceList(list);
    }

    private ActivityController<GuardActivity> launch(String mode) {
        Intent i = new Intent(ApplicationProvider.getApplicationContext(), GuardActivity.class);
        if (mode != null) i.putExtra("mode", mode);
        return Robolectric.buildActivity(GuardActivity.class, i);
    }

    private AlertDialog dialog() {
        return ShadowAlertDialog.getLatestAlertDialog();
    }

    private String status(GuardActivity a) {
        // The second child of the root layout is the status line.
        android.view.ViewGroup root = (android.view.ViewGroup) ((android.view.ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        return ((TextView) root.getChildAt(1)).getText().toString();
    }

    @Test public void noAccessibilityService_isAllowed() {
        enable();
        ActivityController<GuardActivity> c = launch("RESUME").create().start().resume();
        assertTrue(status(c.get()).startsWith("Allowed"));
        assertTrue(dialog() == null || !dialog().isShowing());
    }

    @Test public void thirdPartyService_isBlockedWithTheRealWording() {
        enable(service("Nudge Scroll Tracker", false));
        ActivityController<GuardActivity> c = launch("RESUME").create().start().resume();
        assertTrue(status(c.get()).startsWith("BLOCKED"));
        AlertDialog d = dialog();
        assertNotNull(d);
        assertTrue(d.isShowing());
        assertEquals("Third party accessibility services enabled",
                shadowOf(d).getTitle().toString());
        assertTrue(shadowOf(d).getMessage().toString().contains("Nudge Scroll Tracker"));
    }

    @Test public void systemServiceOnly_isAllowed() {
        enable(service("Talk Back", true));
        ActivityController<GuardActivity> c = launch("RESUME").create().start().resume();
        assertTrue(status(c.get()).startsWith("Allowed"));
    }

    @Test public void resumeMode_unblocksOnceTheServiceIsGone() {
        enable(service("Nudge Scroll Tracker", false));
        ActivityController<GuardActivity> c = launch("RESUME").create().start().resume();
        assertTrue(dialog().isShowing());

        enable();                       // the service switched itself off
        c.pause().resume();             // the user reopens the app
        assertTrue(status(c.get()).startsWith("Allowed"));
        assertFalse(dialog().isShowing());
    }

    @Test public void launchMode_checksOnlyOnce() {
        enable();
        ActivityController<GuardActivity> c = launch("LAUNCH").create().start().resume();
        assertTrue(status(c.get()).startsWith("Allowed"));

        enable(service("Nudge Scroll Tracker", false));
        c.pause().resume();             // coming back does not re-check in LAUNCH mode
        assertTrue(status(c.get()).startsWith("Allowed"));
    }

    @Test public void periodicMode_catchesAServiceSwitchedOnLater() {
        enable();
        ActivityController<GuardActivity> c = launch("PERIODIC").create().start().resume();
        assertTrue(dialog() == null || !dialog().isShowing());

        enable(service("Nudge Scroll Tracker", false));
        ShadowLooper.idleMainLooper(Duration.ofSeconds(2).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue(status(c.get()).startsWith("BLOCKED"));
    }
}
