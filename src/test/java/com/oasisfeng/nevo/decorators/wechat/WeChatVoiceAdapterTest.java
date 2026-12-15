package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;
import static org.junit.Assert.*;

public class WeChatVoiceAdapterTest {
    @Test public void profilesRequireBothNameAndCodeAndKeepDifferentCacheSignatures() {
        assertNull(WeChatVoiceAdapter.profile("8.0.79", 3182));
        assertNull(WeChatVoiceAdapter.profile("8.0.80", 3183));
        assertEquals("r1", WeChatVoiceAdapter.profile("8.0.80", 3200).cacheGet());
        assertEquals("m1", WeChatVoiceAdapter.profile("8.0.79", 3183).cacheGet());
        assertEquals("P1", WeChatVoiceAdapter.profile("8.0.79", 3200).cacheGet());
    }
    @Test public void syncedVoiceCanBeCompleteWithoutDownloadByteCounts() {
        assertTrue(WeChatVoiceAdapter.audioReceived(128, 0, 99));
        assertTrue(WeChatVoiceAdapter.audioReceived(0, 0, 99));
        assertFalse(WeChatVoiceAdapter.audioReceived(128, 0, 6));
        assertFalse(WeChatVoiceAdapter.audioReceived(0, 0, 5));
        assertTrue(WeChatVoiceAdapter.audioReceived(128, 128, 6));
    }
    @Test public void conversationTypeMatchesBothGroupChatroomSuffixes() {
        assertEquals(2, WeChatVoiceAdapter.conversationType("synthetic@chatroom"));
        assertEquals(2, WeChatVoiceAdapter.conversationType("synthetic@im.chatroom"));
        assertEquals(1, WeChatVoiceAdapter.conversationType("synthetic-peer"));
        assertEquals(1, WeChatVoiceAdapter.conversationType(null));
    }
    public static class Signature {
        public static String staticText() { return ""; }
        public int wrongReturn() { return 0; }
        public static long field;
    }
    public static class BaseMessage { private long field_msgSvrId; }
    public static class Message extends BaseMessage {}
    public enum Resource { AUDIO }
    @Test public void audioResourceUsesTypedValueOfInsteadOfObfuscatedField() throws Exception {
        java.lang.reflect.Method valueOf = WeChatReflect.declaredMethod(Resource.class, "valueOf",
                Resource.class, true, String.class);
        assertSame(Resource.AUDIO, valueOf.invoke(null, "AUDIO"));
        try { WeChatReflect.declaredMethod(Resource.class, "valueOf", Object.class, true, String.class); fail(); }
        catch (NoSuchMethodException expected) { }
    }
    @Test public void privateInheritedMessageIdentityIsResolvedWithoutDecompilerAliases() throws Exception {
        Message message = new Message();
        java.lang.reflect.Field field = WeChatReflect.instanceField(Message.class, "field_msgSvrId", long.class);
        field.setLong(message, 123);
        assertEquals(123, field.getLong(message));
    }
    @Test public void methodRejectsWrongReturnAndStaticness() {
        try { WeChatReflect.concreteMethod(Signature.class, "staticText", String.class); fail(); }
        catch (IllegalStateException expected) { }
        try { WeChatReflect.concreteMethod(Signature.class, "wrongReturn", long.class); fail(); }
        catch (IllegalStateException expected) { }
        assertNotNull(WeChatReflect.staticMethod(Signature.class, "staticText", String.class));
    }
    @Test public void fieldsRejectStaticIdentity() throws Exception {
        try { WeChatReflect.instanceField(Signature.class, "field", long.class); fail(); }
        catch (IllegalStateException expected) { }
    }
}
