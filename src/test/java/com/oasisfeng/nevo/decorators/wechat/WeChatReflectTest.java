package com.oasisfeng.nevo.decorators.wechat;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class WeChatReflectTest {
	@Test public void findFieldInHierarchyResolvesDeclaredAndInheritedFields() throws Exception {
		Field own = WeChatReflect.findFieldInHierarchy(Child.class, "childText");
		Field inherited = WeChatReflect.findFieldInHierarchy(Child.class, "parentText");
		Child instance = new Child();

		assertEquals(Child.class, own.getDeclaringClass());
		assertEquals(Parent.class, inherited.getDeclaringClass());
		assertEquals("child", own.get(instance));
		assertEquals("parent", inherited.get(instance));
		assertThrows(NoSuchFieldException.class, () -> WeChatReflect.findFieldInHierarchy(Child.class, "missing"));
	}

	@Test public void instanceFieldValidatesTypeAndNonStaticModifier() throws Exception {
		Field inherited = WeChatReflect.instanceField(Child.class, "parentText", String.class);
		assertEquals(Parent.class, inherited.getDeclaringClass());

		assertThrows(IllegalStateException.class, () -> WeChatReflect.instanceField(Child.class, "parentText", CharSequence.class));
		assertThrows(IllegalStateException.class, () -> WeChatReflect.instanceField(Child.class, "staticText", String.class));
		assertThrows(NoSuchFieldException.class, () -> WeChatReflect.instanceField(Child.class, "missing", String.class));
	}

	@Test public void staticMethodValidatesStaticModifierAndReturnType() throws Exception {
		Method method = WeChatReflect.staticMethod(Child.class, "staticCall", String.class, int.class);
		assertEquals(Parent.class, method.getDeclaringClass());
		assertEquals("7", method.invoke(null, 7));

		assertThrows(IllegalStateException.class, () -> WeChatReflect.staticMethod(Child.class, "instanceCall", String.class, int.class));
		assertThrows(IllegalStateException.class, () -> WeChatReflect.staticMethod(Child.class, "staticCall", Object.class, int.class));
		assertThrows(NoSuchMethodError.class, () -> WeChatReflect.staticMethod(Child.class, "staticCall", String.class, long.class));
	}

	@Test public void instanceMethodAcceptsConcreteAndAbstractAndRejectsStaticOrWrongReturn() {
		Method inherited = WeChatReflect.instanceMethod(Child.class, "instanceCall", String.class, int.class);
		Method abstractOne = WeChatReflect.instanceMethod(AbstractBase.class, "abstractCall", boolean.class);
		assertEquals(Parent.class, inherited.getDeclaringClass());
		assertEquals(AbstractBase.class, abstractOne.getDeclaringClass());

		assertThrows(IllegalStateException.class, () -> WeChatReflect.instanceMethod(Child.class, "staticCall", String.class, int.class));
		assertThrows(IllegalStateException.class, () -> WeChatReflect.instanceMethod(Child.class, "instanceCall", Object.class, int.class));
		assertThrows(NoSuchMethodError.class, () -> WeChatReflect.instanceMethod(Child.class, "missing", void.class));
	}

	@Test public void concreteMethodRejectsAbstractMethods() throws Exception {
		Method concrete = WeChatReflect.concreteMethod(Child.class, "abstractCall", boolean.class);
		assertTrue((Boolean) concrete.invoke(new Child()));

		assertThrows(IllegalStateException.class, () -> WeChatReflect.concreteMethod(AbstractBase.class, "abstractCall", boolean.class));
		assertThrows(IllegalStateException.class, () -> WeChatReflect.concreteMethod(Child.class, "staticCall", String.class, int.class));
		assertThrows(IllegalStateException.class, () -> WeChatReflect.concreteMethod(Child.class, "abstractCall", Object.class));
	}

	@Test public void declaredMethodChecksExactOwnerStaticReturnAndConcrete() throws Exception {
		Method declaredInstance = WeChatReflect.declaredMethod(Child.class, "childOnly", int.class, false, String.class);
		Method declaredStatic = WeChatReflect.declaredMethod(Parent.class, "staticCall", String.class, true, int.class);
		assertEquals(3, declaredInstance.invoke(new Child(), "abc"));
		assertEquals("9", declaredStatic.invoke(null, 9));

		// Inherited-only methods are not declared on Child.
		assertThrows(NoSuchMethodException.class,
				() -> WeChatReflect.declaredMethod(Child.class, "instanceCall", String.class, false, int.class));
		// Static/instance mismatch, return type mismatch, and abstract methods are rejected.
		assertThrows(NoSuchMethodException.class,
				() -> WeChatReflect.declaredMethod(Child.class, "childOnly", int.class, true, String.class));
		assertThrows(NoSuchMethodException.class,
				() -> WeChatReflect.declaredMethod(Parent.class, "staticCall", String.class, false, int.class));
		assertThrows(NoSuchMethodException.class,
				() -> WeChatReflect.declaredMethod(Child.class, "childOnly", long.class, false, String.class));
		assertThrows(NoSuchMethodException.class,
				() -> WeChatReflect.declaredMethod(AbstractBase.class, "abstractCall", boolean.class, false));
	}

	@Test public void declaredFieldChecksExactOwnerTypeAndNonStatic() throws Exception {
		Field field = WeChatReflect.declaredField(Child.class, "childText", String.class);
		assertEquals("child", field.get(new Child()));

		assertThrows(NoSuchFieldException.class, () -> WeChatReflect.declaredField(Child.class, "parentText", String.class));
		assertThrows(NoSuchFieldException.class, () -> WeChatReflect.declaredField(Child.class, "childText", Object.class));
		assertThrows(NoSuchFieldException.class, () -> WeChatReflect.declaredField(Parent.class, "staticText", String.class));
	}

	private abstract static class AbstractBase {
		abstract boolean abstractCall();
	}

	private abstract static class Parent extends AbstractBase {
		@SuppressWarnings("unused") private final String parentText = "parent";
		@SuppressWarnings("unused") private static final String staticText = "static";

		@SuppressWarnings("unused") private static String staticCall(int n) { return Integer.toString(n); }
		@SuppressWarnings("unused") private String instanceCall(int n) { return Integer.toString(n); }
	}

	private static final class Child extends Parent {
		@SuppressWarnings("unused") private final String childText = "child";

		@Override boolean abstractCall() { return true; }
		@SuppressWarnings("unused") private int childOnly(String value) { return value.length(); }
	}
}
