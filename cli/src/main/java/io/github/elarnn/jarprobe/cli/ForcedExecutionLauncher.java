/*
 * Copyright (c) 2026 Elarnn
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package io.github.elarnn.jarprobe.cli;

import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs in the target JVM under the agent (stage 8). Takes the list of suspicious methods found
 * by static analysis and tries to call them to provoke behavior that does not occur on ordinary loading:
 * static methods - directly via reflection, instance methods (including event handlers
 * such as player join) - by creating an instance of the class. Arguments are stubs (null/0/empty); the goal is not
 * a correct call but to make the side effects fire, which the agent records.
 *
 * Runs as a separate process (ForcedExecutor), so an exception from one method must not
 * bring down the whole pass - every call is wrapped in try/catch, and most stub calls are expected to fail.
 */
public final class ForcedExecutionLauncher {

    private ForcedExecutionLauncher() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("usage: ForcedExecutionLauncher <targetJar> <specsFile>");
            return;
        }
        Path targetJar = Path.of(args[0]);
        List<String> specs = readSpecs(Path.of(args[1]));
        try (URLClassLoader loader = new URLClassLoader(new URL[]{targetJar.toUri().toURL()},
                ClassLoader.getSystemClassLoader())) {
            Map<String, Object> instances = new HashMap<>();
            for (String spec : specs) {
                forceInvoke(loader, instances, spec);
            }
        }
    }

    /** One class#method specifier per line; empty lines are skipped. */
    private static List<String> readSpecs(Path specsFile) throws IOException {
        List<String> specs = new ArrayList<>();
        for (String line : Files.readAllLines(specsFile, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                specs.add(line.strip());
            }
        }
        return specs;
    }

    private static void forceInvoke(ClassLoader loader, Map<String, Object> instances, String spec) {
        int hash = spec.indexOf('#');
        if (hash <= 0) {
            System.out.println("forced: skipped an invalid specifier " + spec);
            return;
        }
        String className = spec.substring(0, hash);
        String methodName = spec.substring(hash + 1);

        Class<?> type;
        try {
            type = Class.forName(className, false, loader);
        } catch (Throwable e) {
            System.out.println("forced: the class did not load: " + className + ": " + e);
            return;
        }

        List<Method> methods = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(methodName)) {
                methods.add(method);
            }
        }
        if (methods.isEmpty()) {
            System.out.println("forced: no method " + spec);
            return;
        }
        for (Method method : methods) {
            invokeOne(type, method, instances, spec);
        }
    }

    private static void invokeOne(Class<?> type, Method method, Map<String, Object> instances, String spec) {
        try {
            method.setAccessible(true);
            Object target = Modifier.isStatic(method.getModifiers()) ? null : instance(type, instances);
            if (target == null && !Modifier.isStatic(method.getModifiers())) {
                System.out.println("forced: could not create an instance of " + type.getName() + " for " + spec);
                return;
            }
            method.invoke(target, stubArguments(method.getParameterTypes()));
            System.out.println("forced: called " + spec);
        } catch (Throwable e) {
            // Expected: stub arguments often cause an exception after the side effect has already happened.
            System.out.println("forced: " + spec + " ended with the exception " + rootCause(e));
        }
    }

    /** Class instance for calling an instance method: cached so that different methods share one object. */
    private static Object instance(Class<?> type, Map<String, Object> instances) {
        if (instances.containsKey(type.getName())) {
            return instances.get(type.getName());
        }
        Object created = create(type);
        instances.put(type.getName(), created);
        return created;
    }

    private static Object create(Class<?> type) {
        Constructor<?> noArg = null;
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (constructor.getParameterCount() == 0) {
                noArg = constructor;
                break;
            }
        }
        try {
            if (noArg != null) {
                noArg.setAccessible(true);
                return noArg.newInstance();
            }
            Constructor<?> any = type.getDeclaredConstructors().length > 0
                    ? type.getDeclaredConstructors()[0] : null;
            if (any != null) {
                any.setAccessible(true);
                return any.newInstance(stubArguments(any.getParameterTypes()));
            }
        } catch (Throwable e) {
            return null;
        }
        return null;
    }

    private static Object[] stubArguments(Class<?>[] parameterTypes) {
        Object[] args = new Object[parameterTypes.length];
        for (int i = 0; i < parameterTypes.length; i++) {
            args[i] = stub(parameterTypes[i]);
        }
        return args;
    }

    private static Object stub(Class<?> type) {
        if (!type.isPrimitive()) {
            if (type.isArray()) {
                return Array.newInstance(type.getComponentType(), 0);
            }
            return type == String.class ? "" : null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        return 0;
    }

    private static String rootCause(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause.toString();
    }
}
