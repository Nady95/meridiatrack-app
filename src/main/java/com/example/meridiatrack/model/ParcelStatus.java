package com.example.meridiatrack.model;

/**
 * Statuts du cycle de vie d'un colis (spec §4). Les transitions autorisées sont définies dans
 * le service, pas ici.
 */
public enum ParcelStatus {
    CREATED,
    PICKED_UP,
    IN_TRANSIT,
    OUT_FOR_DELIVERY,
    DELIVERED,
    FAILED_ATTEMPT,
    RETURNED
}
