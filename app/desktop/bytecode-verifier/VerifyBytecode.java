/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 加载并链接目录中所有 jar 的全部类, 有类无法通过 JVM 字节码校验时以非 0 退出.
 *
 * 用法: {@code java -Xverify:all VerifyBytecode.java <jar 目录>}. 链接类时 JVM 校验它的全部方法.
 * 只统计 {@link VerifyError} 和 {@link ClassFormatError}: 依赖的可选库不在目录中 (例如 Android, JavaFX)
 * 时出现的 {@link LinkageError} 在应用运行时也不会触发, 不算失败.
 */
public class VerifyBytecode {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        File[] jars = dir.listFiles((d, name) -> name.endsWith(".jar"));
        if (jars == null || jars.length == 0) {
            System.err.println("No jars in " + dir);
            System.exit(2);
        }
        Arrays.sort(jars);
        List<URL> urls = new ArrayList<>();
        for (File jar : jars) urls.add(jar.toURI().toURL());

        int total = 0;
        int linkageErrors = 0;
        List<String> failures = new ArrayList<>();
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(new URL[0]), ClassLoader.getPlatformClassLoader())) {
            for (File jar : jars) {
                try (JarFile file = new JarFile(jar)) {
                    Enumeration<JarEntry> entries = file.entries();
                    while (entries.hasMoreElements()) {
                        String name = entries.nextElement().getName();
                        if (!name.endsWith(".class") || name.startsWith("META-INF/") || name.endsWith("module-info.class")) {
                            continue;
                        }
                        String className = name.substring(0, name.length() - ".class".length()).replace('/', '.');
                        total++;
                        try {
                            Class.forName(className, false, loader).getDeclaredMethods();
                        } catch (VerifyError | ClassFormatError e) {
                            failures.add(jar.getName() + ": " + className + ": " + e.getMessage().lines().findFirst().orElse(""));
                        } catch (LinkageError | ClassNotFoundException e) {
                            linkageErrors++;
                        }
                    }
                }
            }
        }
        System.out.printf("Verified %d classes in %s: %d invalid, %d skipped (missing optional dependencies)%n",
            total, dir, failures.size(), linkageErrors);
        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
    }
}
