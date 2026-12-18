package com.example.meridiatrack.model;

import java.time.Instant;

/**
 * Événement de suivi d'un colis (spec §3.4). Immuable et jamais modifié ni supprimé (RG-05).
 *
 * @param id identifiant unique, croissant dans l'ordre d'insertion (départage les horodatages
 *     égaux)
 * @param parcelTrackingNumber numéro de suivi du colis concerné
 * @param status statut atteint par le colis
 * @param timestamp horodatage fixé par le système
 * @param location lieu de l'événement ({@code null} pour l'événement {@code CREATED})
 * @param comment commentaire facultatif ({@code null} si absent)
 */
public record TrackingEvent(
        long id,
        String parcelTrackingNumber,
        ParcelStatus status,
        Instant timestamp,
        String location,
        String comment) {
}
