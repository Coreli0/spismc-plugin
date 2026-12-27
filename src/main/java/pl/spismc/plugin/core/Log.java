package pl.spismc.plugin.core;

/** Konsola silnika. Każdy ma własny logger, a reszta kodu nie musi wiedzieć jaki. */
public interface Log {
    void info(String text);

    void warn(String text);
}
