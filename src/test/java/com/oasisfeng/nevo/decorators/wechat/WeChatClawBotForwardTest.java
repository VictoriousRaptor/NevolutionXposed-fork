package com.oasisfeng.nevo.decorators.wechat;

import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotForward.ACTIONS;
import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotForward.ENTRY;
import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotForward.profile;
import static com.oasisfeng.nevo.decorators.wechat.WeChatClawBotForward.restoreEntryFlag;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class WeChatClawBotForwardTest {
    @Test public void selectsExactForwardProfiles() {
        assertEquals("r90.b0", profile("8.0.80", 3200).forwardAction());
        assertEquals("r90.b0", profile("8.0.80", 3202).forwardAction());
        assertEquals("r90.b0", profile("8.0.80", 3204).forwardAction());
        assertEquals("o80.b0", profile("8.0.80", 3220).forwardAction());
        assertNull(profile("8.0.79", 3200));
        assertNull(profile("8.0.79", 3204));
        assertNull(profile("8.0.80", 3201));
    }

    @Test public void restoresMissingOrFalseFlagOnForwardPickers() {
        for (int code : new int[]{3202, 3220}) {
            String action = profile("8.0.80", code).forwardAction();
            Intent missing = picker(action);
            Intent hidden = picker(action).putExtra(ENTRY, false);
            for (Intent intent : List.of(missing, hidden)) {
                assertTrue(restoreEntryFlag(intent, action));
                assertTrue(intent.getBooleanExtra(ENTRY, false));
                assertFalse(restoreEntryFlag(intent, action));
            }
        }
    }

    @Test public void leavesOtherContactPickersAlone() {
        String action = profile("8.0.80", 3202).forwardAction();
        assertFalse(restoreEntryFlag(null, action));
        for (Intent intent : List.of(new Intent(), picker("example.ContactAction"))) {
            assertFalse(restoreEntryFlag(intent, action));
            assertFalse(intent.hasExtra(ENTRY));
        }
    }

    private static Intent picker(String action) {
        return new Intent().putStringArrayListExtra(ACTIONS, new ArrayList<>(List.of(action)));
    }
}
