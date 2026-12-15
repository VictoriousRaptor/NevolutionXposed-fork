package com.oasisfeng.nevo.decorators.wechat;

import com.oasisfeng.nevo.decorators.wechat.ConversationManager.Conversation;
import org.junit.Test;
import static org.junit.Assert.*;

public class ConversationClassificationTest {
    @Test public void noEvidenceRemainsUnknown() {
        assertEquals(Conversation.TYPE_UNKNOWN, ConversationClassification.resolve(null, null, null).type);
        assertEquals(Conversation.TYPE_UNKNOWN, ConversationClassification.resolve(" ", null, null).type);
    }
    @Test public void talkerClassifiesSupportedKinds() {
        assertEquals(Conversation.TYPE_DIRECT_MESSAGE, ConversationClassification.resolve("wxid_alice", null, null).type);
        assertEquals(Conversation.TYPE_GROUP_CHAT, ConversationClassification.resolve("123@chatroom", null, null).type);
        assertEquals(Conversation.TYPE_GROUP_CHAT, ConversationClassification.resolve("123@im.chatroom", null, null).type);
        assertEquals(Conversation.TYPE_BOT, ConversationClassification.resolve("gh_service", null, null).type);
    }
    @Test public void talkerOverridesConflictingNativeFlag() {
        assertEquals(Conversation.TYPE_DIRECT_MESSAGE, ConversationClassification.resolve("alice", true, null).type);
        assertEquals(Conversation.TYPE_GROUP_CHAT, ConversationClassification.resolve("x@chatroom", false, null).type);
    }
    @Test public void explicitNativeFlagIsEvidenceButMissingFlagIsNotFalse() {
        assertEquals(Conversation.TYPE_DIRECT_MESSAGE, ConversationClassification.resolve(null, false, null).type);
        assertEquals(Conversation.TYPE_GROUP_CHAT, ConversationClassification.resolve(null, true, null).type);
        assertEquals(Conversation.TYPE_UNKNOWN, ConversationClassification.resolve(null, null, null).type);
    }
    @Test public void knownConversationSurvivesMissingFields() {
        ConversationClassification.Decision direct = ConversationClassification.resolve("alice", null, null);
        assertSame(direct, ConversationClassification.resolve(null, null, direct));
    }
    @Test public void unverifiedCachedGuessIsDiscarded() {
        ConversationClassification.Decision old = new ConversationClassification.Decision(
                Conversation.TYPE_GROUP_CHAT, ConversationClassification.Source.UNKNOWN);
        assertEquals(Conversation.TYPE_UNKNOWN, ConversationClassification.resolve(null, null, old).type);
    }
    @Test public void nativeEvidenceOverridesEarlierNativeEvidence() {
        ConversationClassification.Decision old = ConversationClassification.resolve(null, true, null);
        assertEquals(Conversation.TYPE_DIRECT_MESSAGE, ConversationClassification.resolve(null, false, old).type);
    }
    @Test public void identityEqualityRequiresKnownKeys() {
        assertFalse(ConversationClassification.sameKnownTalker(null, null));
        assertFalse(ConversationClassification.sameKnownTalker("", ""));
        assertTrue(ConversationClassification.sameKnownTalker("alice", "alice"));
        assertFalse(ConversationClassification.sameKnownTalker("alice", "bob"));
    }
}
