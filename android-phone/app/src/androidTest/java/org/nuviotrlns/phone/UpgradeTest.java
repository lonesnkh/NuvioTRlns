package org.nuviotrlns.phone;

import static org.junit.Assert.assertEquals;
import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class UpgradeTest {
    @Test public void preservesPrivatePreferencesAndEncryptedFamilyLink() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        LinkVault vault = new LinkVault(context);
        var preferences = context.getSharedPreferences("upgrade-fixture", Context.MODE_PRIVATE);
        String account = "00000000-0000-4000-8000-000000000001";
        String profile = "00000000-0000-4000-8000-000000000005";
        String profileSecret = "temporary-fixture-profile-ticket";
        String origin = "https://fixture.family.workers.dev";
        FamilyApi api = new FamilyApi(origin + "/p/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/addon/manifest.json");
        String phase = InstrumentationRegistry.getArguments().getString("phase");
        if ("seed".equals(phase)) {
            assertEquals(100, context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode());
            preferences.edit().putInt("positionMs", 326_000).commit();
            FamilyApi.Login login = new FamilyApi.Login(api, "fixture-access-token", new JSONObject()
                    .put("account", account).put("refresh", "fixture-refresh-token"));
            FamilySync.save(vault, login);
            vault.write("native-repos:" + api.localProfileKey(), new JSONObject()
                    .put("repositories", new JSONArray().put(new JSONObject()
                            .put("url", "https://fixture.example.org/manifest.json").put("enabled", false)))
                    .put("revision", 4).put("dirty", true).put("localStremio", new JSONArray()).toString());
            FamilySync sync = FamilySync.open(vault, api);
            sync.checkpoint("series/tmdb:70523:1:2", -1, 326_000, 500_000, true);
            sync.forProfile(profile, profileSecret).checkpoint("series/tmdb:70523:1:2", -1, 120_000, 500_000, true);
        } else {
            assertEquals("verify", phase);
            assertEquals(101, context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode());
        }
        assertEquals(api.link(), vault.read());
        assertEquals(326_000, preferences.getInt("positionMs", 0));
        JSONArray outbox = new JSONArray(vault.read("outbox/fixture.family.workers.dev/" + account));
        assertEquals(2, outbox.length());
        assertEquals(326_000, outbox.getJSONObject(0).getJSONObject("value").getLong("positionMs"));
        assertEquals("history", outbox.getJSONObject(1).getString("scope"));
        String separate = vault.read("outbox/fixture.family.workers.dev/" + account + "/profile/" + profile);
        assertEquals(120_000, new JSONArray(separate).getJSONObject(0).getJSONObject("value").getLong("positionMs"));
        org.junit.Assert.assertFalse(separate.contains(profileSecret));
    }
}
