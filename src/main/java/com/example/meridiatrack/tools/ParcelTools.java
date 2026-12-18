package com.example.meridiatrack.tools;

import com.example.meridiatrack.model.Parcel;
import com.example.meridiatrack.model.ParcelHistory;
import com.example.meridiatrack.model.ParcelStatus;
import com.example.meridiatrack.service.ParcelService;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Outils MCP du suivi de colis MéridiaTrack. Simple façade : toute la logique et la validation
 * sont dans {@link ParcelService}.
 *
 * <p>Les exceptions du service ({@link IllegalArgumentException}, {@link IllegalStateException})
 * sont converties par Spring AI en résultat d'outil {@code isError: true} portant leur message.
 * Les descriptions {@code @McpTool} sont le contrat lu par le client MCP.
 */
@Component
public class ParcelTools {

    private final ParcelService parcelService;

    /**
     * @param parcelService service auquel chaque outil délègue
     */
    public ParcelTools(ParcelService parcelService) {
        this.parcelService = parcelService;
    }

    /** Outil {@code create_parcel} : délègue à {@link ParcelService#createParcel}. */
    @McpTool(name = "create_parcel", description = """
            Enregistre un nouveau colis au statut CREATED, lui attribue un numéro de suivi unique \
            au format MT-AAAAMMJJ-NNNNNN (date du jour, séquence repartant à 000001 chaque jour) \
            et crée son premier événement de suivi CREATED, sans lieu.
            À utiliser lors de la prise en charge d'un envoi, avant tout changement de statut.
            Renvoie le colis créé : trackingNumber, sender, recipient, deliveryAddress, weight, \
            status et promisedDate.
            Échoue, sans rien enregistrer, si un champ obligatoire est vide, si le poids est hors \
            de 0,1 à 30 kg (RG-06) ou si la date de promesse n'est pas au format AAAA-MM-JJ.""")
    public Parcel createParcel(
            @McpToolParam(description = "Expéditeur (personne ou entreprise). Obligatoire, non vide.")
            String sender,
            @McpToolParam(description = "Destinataire du colis. Obligatoire, non vide.")
            String recipient,
            @McpToolParam(description = "Adresse de livraison complète. Obligatoire, non vide.")
            String deliveryAddress,
            @McpToolParam(description = "Poids en kg, entre 0.1 et 30 inclus (RG-06).")
            Double weight,
            @McpToolParam(description = "Date de livraison promise, au format ISO AAAA-MM-JJ (ex. 2026-12-21).")
            String promisedDate) {
        return parcelService.createParcel(sender, recipient, deliveryAddress, weight, promisedDate);
    }

    /** Outil {@code update_parcel_status} : délègue à {@link ParcelService#changeStatus}. */
    @McpTool(name = "update_parcel_status", description = """
            Fait passer un colis à un nouveau statut et enregistre un événement de suivi horodaté \
            par le système, avec le lieu et le commentaire éventuel (RG-05).
            Transitions autorisées : CREATED → PICKED_UP ; PICKED_UP → IN_TRANSIT ; \
            IN_TRANSIT → OUT_FOR_DELIVERY ; OUT_FOR_DELIVERY → DELIVERED ou FAILED_ATTEMPT ; \
            FAILED_ATTEMPT → OUT_FOR_DELIVERY ou RETURNED. DELIVERED et RETURNED sont finaux. \
            Une demande vers le statut actuel est refusée.
            RG-02 : 3 tentatives de livraison au maximum. Après 3 passages à FAILED_ATTEMPT, \
            FAILED_ATTEMPT → OUT_FOR_DELIVERY est refusé et seul RETURNED est accepté. Le retour \
            à l'expéditeur n'est jamais automatique : il doit être demandé, et il est possible \
            dès le 1er échec.
            Renvoie le colis mis à jour.
            Échoue, sans rien modifier, si le numéro est mal formé (format MT-AAAAMMJJ-NNNNNN), \
            si le statut ou le lieu est absent, si le colis est introuvable, si la transition \
            est interdite ou si la limite de tentatives (RG-02) est atteinte.""")
    public Parcel updateParcelStatus(
            @McpToolParam(description = "Numéro de suivi du colis, au format MT-AAAAMMJJ-NNNNNN.")
            String trackingNumber,
            @McpToolParam(description = "Nouveau statut demandé.")
            ParcelStatus status,
            @McpToolParam(description = "Lieu de l'événement (ville, dépôt...). Obligatoire, non vide.")
            String location,
            @McpToolParam(description = "Commentaire facultatif.", required = false)
            String comment) {
        return parcelService.changeStatus(trackingNumber, status, location, comment);
    }

    /** Outil {@code get_parcel_history} : délègue à {@link ParcelService#getHistory}. */
    @McpTool(name = "get_parcel_history", description = """
            Consulte un colis et son historique de suivi complet : les informations du colis, \
            dont son statut actuel, puis tous ses événements du plus ancien au plus récent \
            (horodatage, statut, lieu, commentaire). Lecture seule.
            Échoue si le numéro est mal formé (format MT-AAAAMMJJ-NNNNNN) ou si le colis est \
            introuvable.""")
    public ParcelHistory getParcelHistory(
            @McpToolParam(description = "Numéro de suivi du colis, au format MT-AAAAMMJJ-NNNNNN.")
            String trackingNumber) {
        return parcelService.getHistory(trackingNumber);
    }
}
