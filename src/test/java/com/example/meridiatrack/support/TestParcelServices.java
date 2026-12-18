package com.example.meridiatrack.support;

import com.example.meridiatrack.model.ParcelData;
import com.example.meridiatrack.service.ParcelService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fabrique de {@link ParcelService} pour les tests, sur un fichier situé dans un répertoire
 * temporaire ({@code @TempDir}). N'accède jamais à {@code data/} ni à {@code backlog/}.
 */
public final class TestParcelServices {

    /** Nom du fichier de stockage créé dans le répertoire temporaire. */
    public static final String STORAGE_FILE_NAME = "parcels.json";

    private TestParcelServices() {
    }

    /** Mapper Jackson 3 par défaut (dates ISO-8601, comme le bean fourni par Spring Boot). */
    public static ObjectMapper objectMapper() {
        return JsonMapper.builder().build();
    }

    /** Chemin du fichier de stockage dans {@code tempDir}. */
    public static Path storageFile(Path tempDir) {
        return tempDir.resolve(STORAGE_FILE_NAME);
    }

    /** Service sur {@code tempDir/parcels.json}, avec l'horloge fournie. */
    public static ParcelService newService(Path tempDir, Clock clock) {
        return new ParcelService(objectMapper(), clock, storageFile(tempDir).toString());
    }

    /** Relit l'instantané persisté ; renvoie un instantané vide si le fichier n'existe pas. */
    public static ParcelData readStorage(Path tempDir) {
        Path file = storageFile(tempDir);
        if (Files.notExists(file)) {
            return new ParcelData(null, null);
        }
        try {
            return objectMapper().readValue(Files.readString(file), ParcelData.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Écrit un fichier JSON préchargé dans {@code tempDir/parcels.json}. */
    public static void writeStorage(Path tempDir, String json) {
        try {
            Files.writeString(storageFile(tempDir), json);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
