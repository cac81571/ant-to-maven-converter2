package com.example.jarsha1;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

public final class JarScanner {
    private JarScanner() {
    }

    public static List<Path> findJars(Path root) throws IOException {
        List<Path> jars = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .forEach(jars::add);
        }
        jars.sort(Comparator.comparing(p -> p.toAbsolutePath().toString().toLowerCase(Locale.ROOT)));
        return jars;
    }
}
