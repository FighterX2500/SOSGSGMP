package sosgsgmp.rr;

import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * What the compat uses of SOSDET and SOS GSG MP (the build's needs.txt, written by its ApiNeeds tool from the compiled
 * classes): one line per class ("C owner"), method ("M owner name descriptor") or field ("F owner name descriptor"),
 * owners as internal names. {@link #missing} looks each one up by reflection, without initialising any class.
 */
final class RrApi {

	private RrApi() {
	}

	/** The needs that aren't there, in a readable form; empty when all are. */
	static List<String> missing(List<String> needs, ClassLoader loader) {
		List<String> missing = new ArrayList<>();
		for (String need : needs) {
			if (need.isBlank())
				continue;
			String[] parts = need.trim().split(" ");
			String owner = parts[1].replace('/', '.');
			Class<?> c;
			try {
				c = Class.forName(owner, false, loader);
			} catch (ClassNotFoundException | LinkageError e) {
				missing.add("class " + owner);
				continue;
			}
			if (parts[0].equals("C"))
				continue;
			if (parts.length != 4)
				throw new IllegalArgumentException("SOSGSGMP-RR: bad API need '" + need + "'");
			boolean found;
			try {
				found = parts[0].equals("F") ? hasField(c, parts[2], parts[3]) : hasMethod(c, parts[2], parts[3]);
			} catch (LinkageError e) {
				found = false;
			}
			if (!found)
				missing.add(owner + "." + parts[2] + (parts[0].equals("F") ? ":" : "") + parts[3]);
		}
		return missing;
	}

	private static boolean hasField(Class<?> c, String name, String descriptor) {
		for (Class<?> k = c; k != null; k = k.getSuperclass()) {
			for (Field f : k.getDeclaredFields())
				if (f.getName().equals(name) && f.getType().descriptorString().equals(descriptor))
					return true;
			for (Class<?> i : k.getInterfaces())
				if (hasField(i, name, descriptor))
					return true;
		}
		return false;
	}

	private static boolean hasMethod(Class<?> c, String name, String descriptor) {
		if (name.equals("<init>")) {
			for (Constructor<?> k : c.getDeclaredConstructors())
				if (MethodType.methodType(void.class, k.getParameterTypes()).toMethodDescriptorString().equals(descriptor))
					return true;
			return false;
		}
		for (Class<?> k = c; k != null; k = k.getSuperclass()) {
			for (Method m : k.getDeclaredMethods())
				if (m.getName().equals(name) && MethodType.methodType(m.getReturnType(), m.getParameterTypes()).toMethodDescriptorString().equals(descriptor))
					return true;
			for (Class<?> i : k.getInterfaces())
				if (hasMethod(i, name, descriptor))
					return true;
		}
		return false;
	}
}
