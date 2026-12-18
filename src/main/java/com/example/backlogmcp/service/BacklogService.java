package com.example.backlogmcp.service;

import com.example.backlogmcp.model.SprintSummary;
import com.example.backlogmcp.model.Story;
import com.example.backlogmcp.model.StoryStatus;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Gestion du backlog de user stories, persisté dans un fichier JSON.
 *
 * <p>Le fichier est chargé à la construction du service et réécrit entièrement à chaque
 * modification. Toutes les méthodes publiques sont {@code synchronized} : les appels simultanés
 * (plusieurs clients MCP) sont sérialisés, et la mémoire reste cohérente avec le fichier.
 */
@Service
public class BacklogService {

    private static final Comparator<Story> BY_PRIORITY =
            Comparator.comparingInt(Story::priority).thenComparingLong(Story::id);

    private final ObjectMapper objectMapper;
    private final Path storageFile;
    private final Map<Long, Story> stories = new LinkedHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);

    public BacklogService(
            ObjectMapper objectMapper,
            @Value("${backlog.storage.path:backlog/backlog.json}") String storagePath) {
        this.objectMapper = objectMapper;
        this.storageFile = Path.of(storagePath).toAbsolutePath();
        load();
    }

    /**
     * Retourne les user stories triées par priorité croissante (puis par identifiant).
     *
     * @param statusFilter statut à retenir, ou {@code null} pour toutes les stories
     */
    public synchronized List<Story> listAll(StoryStatus statusFilter) {
        return stories.values().stream()
                .filter(story -> statusFilter == null || story.status() == statusFilter)
                .sorted(BY_PRIORITY)
                .toList();
    }

    /** Crée une user story au statut {@link StoryStatus#TODO} et sauvegarde le backlog. */
    public synchronized Story create(
            String title, String description, List<String> acceptanceCriteria, int priority) {
        requireText(title, "Le titre de la user story est obligatoire");
        requireText(description, "La description de la user story est obligatoire");
        if (acceptanceCriteria == null || acceptanceCriteria.isEmpty()) {
            throw new IllegalArgumentException(
                    "La user story doit avoir au moins un critère d'acceptation");
        }
        if (priority <= 0) {
            throw new IllegalArgumentException(
                    "La priorité doit être un entier strictement positif (reçu : " + priority + ")");
        }

        Story story = new Story(
                nextId.getAndIncrement(),
                title.strip(),
                description.strip(),
                acceptanceCriteria,
                priority,
                StoryStatus.TODO);
        stories.put(story.id(), story);
        try {
            save();
        } catch (RuntimeException e) {
            stories.remove(story.id());
            throw e;
        }
        return story;
    }

    /** Change le statut d'une user story et sauvegarde le backlog. */
    public synchronized Story updateStatus(long id, StoryStatus status) {
        if (status == null) {
            throw new IllegalArgumentException("Le nouveau statut est obligatoire");
        }
        Story current = stories.get(id);
        if (current == null) {
            throw new IllegalArgumentException("User story " + id + " introuvable");
        }
        if (current.status() == status) {
            throw new IllegalStateException(
                    "La user story " + id + " est déjà au statut " + status);
        }

        Story updated = current.withStatus(status);
        stories.put(id, updated);
        try {
            save();
        } catch (RuntimeException e) {
            stories.put(id, current);
            throw e;
        }
        return updated;
    }

    /**
     * Supprime une user story et sauvegarde le backlog. Son identifiant n'est jamais réattribué.
     *
     * @return la story supprimée
     */
    public synchronized Story delete(long id) {
        Story removed = stories.remove(id);
        if (removed == null) {
            throw new IllegalArgumentException("User story " + id + " introuvable");
        }
        try {
            save();
        } catch (RuntimeException e) {
            stories.put(id, removed);
            throw e;
        }
        return removed;
    }

    /** Retourne le nombre total de user stories et leur répartition par statut. */
    public synchronized SprintSummary sprintSummary() {
        Map<StoryStatus, Long> byStatus = new EnumMap<>(StoryStatus.class);
        for (StoryStatus status : StoryStatus.values()) {
            byStatus.put(status, 0L);
        }
        stories.values().forEach(story -> byStatus.merge(story.status(), 1L, Long::sum));
        return new SprintSummary(stories.size(), byStatus);
    }

    private void load() {
        if (Files.notExists(storageFile)) {
            return;
        }
        try (InputStream in = Files.newInputStream(storageFile)) {
            Story[] loaded = objectMapper.readValue(in, Story[].class);
            Arrays.stream(loaded).forEach(story -> stories.put(story.id(), story));
            long maxId = stories.keySet().stream().mapToLong(Long::longValue).max().orElse(0);
            nextId.set(maxId + 1);
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "Impossible de lire le backlog " + storageFile, e);
        }
    }

    /** Écrit dans un fichier temporaire puis le renomme, pour ne jamais laisser un JSON tronqué. */
    private void save() {
        try {
            Path parent = storageFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = storageFile.resolveSibling(storageFile.getFileName() + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                List<Story> byId = stories.values().stream()
                        .sorted(Comparator.comparingLong(Story::id))
                        .toList();
                objectMapper.writerWithDefaultPrettyPrinter().writeValue(out, byId);
            }
            Files.move(tmp, storageFile,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "Impossible d'enregistrer le backlog " + storageFile, e);
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
