package com.example.meridiatrack.model;

import java.util.List;

/**
 * Instantané persisté dans le fichier JSON : tous les colis et tous les événements de suivi.
 *
 * @param parcels tous les colis (liste non modifiable)
 * @param events tous les événements de suivi (liste non modifiable)
 */
public record ParcelData(List<Parcel> parcels, List<TrackingEvent> events) {

    /**
     * Copie défensive : les listes sont copiées, et {@code null} (champ absent du JSON) devient
     * une liste vide.
     */
    public ParcelData {
        parcels = parcels == null ? List.of() : List.copyOf(parcels);
        events = events == null ? List.of() : List.copyOf(events);
    }
}
