package com.example.meridiatrack.model;

import java.util.List;

/**
 * Historique de suivi d'un colis : le colis (dont son statut actuel) et ses événements, du plus
 * ancien au plus récent (F-02).
 *
 * @param parcel le colis
 * @param events ses événements de suivi, dans l'ordre fourni (liste non modifiable)
 */
public record ParcelHistory(Parcel parcel, List<TrackingEvent> events) {

    /** Copie défensive : la liste est copiée, et {@code null} devient une liste vide. */
    public ParcelHistory {
        events = events == null ? List.of() : List.copyOf(events);
    }
}
