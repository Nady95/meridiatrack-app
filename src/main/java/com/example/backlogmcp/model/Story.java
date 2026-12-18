package com.example.backlogmcp.model;

import java.util.List;

/**
 * User story du backlog. Immuable : un changement de statut produit une nouvelle instance.
 *
 * @param priority 1 = la plus prioritaire
 */
public record Story(
        long id,
        String title,
        String description,
        List<String> acceptanceCriteria,
        int priority,
        StoryStatus status) {

    public Story {
        acceptanceCriteria = acceptanceCriteria == null ? List.of() : List.copyOf(acceptanceCriteria);
    }

    public Story withStatus(StoryStatus newStatus) {
        return new Story(id, title, description, acceptanceCriteria, priority, newStatus);
    }
}
