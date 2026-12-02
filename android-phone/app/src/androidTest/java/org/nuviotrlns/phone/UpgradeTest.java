package org.nuviotrlns.phone;

import static org.junit.Assert.assertEquals;
import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class UpgradeTest {
    @Test public void preservesPrivatePreferencesAndEncryptedFamilyLink() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        LinkVault vault = new LinkVault(context);
        var preferences = context.getSharedPreferences("upgrade-fixture", Context.MODE_PRIVATE);
        String marker = "synthetic-family-link";
        String phase = InstrumentationRegistry.getArguments().getString("phase");
        if ("seed".equals(phase)) {
            assertEquals(100, context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode());
            vault.write(marker);
            preferences.edit().putInt("positionMs", 326_000).commit();
        } else {
            assertEquals("verify", phase);
            assertEquals(101, context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode());
        }
        assertEquals(marker, vault.read());
        assertEquals(326_000, preferences.getInt("positionMs", 0));
    }
}
