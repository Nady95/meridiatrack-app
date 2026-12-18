package com.example.backlogmcp.tools;

import com.example.backlogmcp.model.SprintSummary;
import com.example.backlogmcp.model.Story;
import com.example.backlogmcp.model.StoryStatus;
import com.example.backlogmcp.service.BacklogService;
import java.util.List;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Outils MCP du backlog. Simple façade : toute la logique et la validation sont dans
 * {@link BacklogService}.
 */
@Component
public class BacklogTools {

    private final BacklogService backlogService;

    public BacklogTools(BacklogService backlogService) {
        this.backlogService = backlogService;
    }

    @McpTool(name = "list_stories", description = """
            Liste les user stories du backlog, triées par priorité croissante (1 = la plus prioritaire).
            À utiliser pour consulter le backlog, choisir les stories d'un sprint ou retrouver \
            l'identifiant d'une story avant de changer son statut.
            Renvoie, pour chaque story : id, title, description, acceptanceCriteria, priority et status.""")
    public List<Story> listStories(
            @McpToolParam(required = false, description = """
                    Statut à filtrer : TODO, IN_PROGRESS, DONE ou BLOCKED. \
                    Omettre pour obtenir toutes les stories.""")
            StoryStatus status) {
        return backlogService.listAll(status);
    }

    @McpTool(name = "create_story", description = """
            Ajoute une nouvelle user story au backlog, au statut TODO, et l'enregistre.
            À utiliser quand un besoin fonctionnel a été cadré avec au moins un critère d'acceptation.
            Renvoie la story créée, avec l'identifiant qui lui a été attribué.""")
    public Story createStory(
            @McpToolParam(description = "Titre court de la story. Obligatoire, non vide.")
            String title,
            @McpToolParam(description = "Description, idéalement au format « En tant que…, je veux…, afin de… ». Obligatoire, non vide.")
            String description,
            @McpToolParam(description = "Critères d'acceptation vérifiables. Au moins un critère.")
            List<String> acceptanceCriteria,
            @McpToolParam(description = "Priorité, entier strictement positif. 1 = la plus prioritaire.")
            int priority) {
        return backlogService.create(title, description, acceptanceCriteria, priority);
    }

    @McpTool(name = "update_story_status", description = """
            Change le statut d'une user story existante et enregistre le backlog.
            À utiliser pour suivre l'avancement : démarrage (IN_PROGRESS), fin (DONE) ou blocage (BLOCKED).
            Échoue si la story n'existe pas ou si elle est déjà au statut demandé.
            Renvoie la story mise à jour.""")
    public Story updateStoryStatus(
            @McpToolParam(description = "Identifiant de la story (voir list_stories).")
            long id,
            @McpToolParam(description = "Nouveau statut : TODO, IN_PROGRESS, DONE ou BLOCKED.")
            StoryStatus status) {
        return backlogService.updateStatus(id, status);
    }

    @McpTool(name = "delete_story", description = """
            Supprime définitivement une user story du backlog et enregistre le backlog.
            À utiliser pour retirer une story obsolète, en doublon ou hors périmètre. \
            Pour une story simplement abandonnée ou bloquée, préférer update_story_status.
            Échoue si la story n'existe pas. Renvoie la story supprimée.""")
    public Story deleteStory(
            @McpToolParam(description = "Identifiant de la story à supprimer (voir list_stories).")
            long id) {
        return backlogService.delete(id);
    }

    @McpTool(name = "sprint_summary", description = """
            Donne une synthèse chiffrée de l'avancement du sprint.
            À utiliser pour un point quotidien, une revue de sprint ou un état d'avancement rapide.
            Renvoie le nombre total de stories (total) et leur nombre pour chaque statut (byStatus).""")
    public SprintSummary sprintSummary() {
        return backlogService.sprintSummary();
    }
}
