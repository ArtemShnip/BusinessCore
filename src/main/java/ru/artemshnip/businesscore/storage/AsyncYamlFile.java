package ru.artemshnip.businesscore.storage;

import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Асинхронная атомарная запись YAML-файла: содержимое пишется во временный файл,
 * затем подменяет основной через {@code ATOMIC_MOVE}.
 */
public final class AsyncYamlFile {

    private final Path file;
    private final ExecutorService executor;
    private final Logger logger;
    private final AtomicReference<CompletableFuture<Void>> lastWrite =
            new AtomicReference<>(CompletableFuture.completedFuture(null));

    public AsyncYamlFile(Path file, ExecutorService executor, Logger logger) {
        this.file = file;
        this.executor = executor;
        this.logger = logger;
    }

    public Path getFile() {
        return file;
    }

    /**
     * Ставит запись в очередь. Записи выполняются последовательно (single-thread executor).
     *
     * @param content готовое содержимое YAML
     */
    public CompletableFuture<Void> saveAsync(String content) {
        CompletableFuture<Void> future = CompletableFuture.runAsync(() -> writeAtomically(content), executor);
        lastWrite.set(future);
        return future;
    }

    /**
     * Записывает содержимое и ожидает завершения (используется при выключении плагина).
     */
    public boolean flush(String content, long timeoutMillis) {
        CompletableFuture<Void> future = saveAsync(content);
        try {
            future.get(timeoutMillis, TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.error("Прервано ожидание записи файла {}", file, e);
            return false;
        } catch (ExecutionException | TimeoutException e) {
            logger.error("Не удалось сохранить файл {}", file, e);
            return false;
        }
    }

    private void writeAtomically(String content) {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, content, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            logger.error("Не удалось записать файл {}", file, e);
        }
    }
}
