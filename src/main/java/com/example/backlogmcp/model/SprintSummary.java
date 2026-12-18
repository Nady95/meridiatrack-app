package com.example.backlogmcp.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Synthèse chiffrée de l'avancement du sprint.
 *
 * @param total    nombre total de user stories
 * @param byStatus nombre de user stories par statut (tous les statuts sont présents, éventuellement à 0)
 */
public record SprintSummary(long total, Map<StoryStatus, Long> byStatus) {

    public SprintSummary {
        EnumMap<StoryStatus, Long> ordered = new EnumMap<>(StoryStatus.class);
        ordered.putAll(byStatus);
        byStatus = Collections.unmodifiableMap(ordered);
    }
}
