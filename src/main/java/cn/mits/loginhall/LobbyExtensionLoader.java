package cn.mits.loginhall;

import cn.mits.loginhall.api.LobbyExtension;
import cn.mits.loginhall.api.LobbyExtensionContext;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;

final class LobbyExtensionLoader implements AutoCloseable {
    private final List<LobbyExtension> loaded = new ArrayList<>();
    private URLClassLoader classLoader;

    static LobbyExtensionLoader load(Path directory, LobbyExtensionContext context) {
        LobbyExtensionLoader manager = new LobbyExtensionLoader();
        manager.enable(directory, context);
        return manager;
    }

    private void enable(Path directory, LobbyExtensionContext context) {
        try {
            Files.createDirectories(directory);
            List<URL> jars;
            try (var paths = Files.list(directory)) {
                jars = paths
                        .filter(path -> path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))
                        .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                        .map(path -> {
                            try {
                                return path.toUri().toURL();
                            } catch (IOException error) {
                                throw new IllegalStateException("Could not read extension JAR " + path, error);
                            }
                        }).toList();
            }

            if (jars.isEmpty()) {
                System.out.println("[Login-Hall] No lobby extensions found in " + directory);
                return;
            }

            // Parent-first loading shares the Login-Hall API and Minestom classes
            // with extensions instead of creating a second embedded server copy.
            this.classLoader = new URLClassLoader(jars.toArray(URL[]::new),
                    LobbyExtension.class.getClassLoader());
            for (LobbyExtension extension : ServiceLoader.load(LobbyExtension.class, this.classLoader)) {
                try {
                    extension.onEnable(context);
                    this.loaded.add(extension);
                    System.out.println("[Login-Hall] Enabled extension: " + extension.getClass().getName());
                } catch (Throwable error) {
                    System.err.println("[Login-Hall] Extension failed to enable ("
                            + extension.getClass().getName() + "): " + error);
                }
            }
        } catch (Throwable error) {
            System.err.println("[Login-Hall] Could not load lobby extensions: " + error);
        }
    }

    @Override
    public void close() {
        for (int i = this.loaded.size() - 1; i >= 0; i--) {
            LobbyExtension extension = this.loaded.get(i);
            try {
                extension.onDisable();
            } catch (Throwable error) {
                System.err.println("[Login-Hall] Extension failed to disable ("
                        + extension.getClass().getName() + "): " + error);
            }
        }
        this.loaded.clear();
        if (this.classLoader != null) {
            try {
                this.classLoader.close();
            } catch (IOException error) {
                System.err.println("[Login-Hall] Could not close extension classloader: " + error);
            }
            this.classLoader = null;
        }
    }
}
