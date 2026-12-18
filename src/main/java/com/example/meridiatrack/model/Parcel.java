package com.example.meridiatrack.model;

import java.time.LocalDate;

/**
 * Colis (spec §3.1). Immuable : un changement de statut produit une nouvelle instance.
 *
 * <p>Ce record ne porte aucune règle métier : la validation est faite par
 * {@code ParcelService}.
 *
 * @param trackingNumber numéro de suivi au format {@code MT-AAAAMMJJ-NNNNNN} (RG-01)
 * @param sender expéditeur
 * @param recipient destinataire
 * @param deliveryAddress adresse de livraison
 * @param weight poids en kg
 * @param status statut actuel du colis
 * @param promisedDate date de livraison promise au client
 */
public record Parcel(
        String trackingNumber,
        String sender,
        String recipient,
        String deliveryAddress,
        double weight,
        ParcelStatus status,
        LocalDate promisedDate) {

    /**
     * Renvoie une copie de ce colis avec un autre statut, sans contrôler la transition.
     *
     * @param newStatus statut de la copie
     * @return un nouveau colis, identique à celui-ci sauf pour le statut
     */
    public Parcel withStatus(ParcelStatus newStatus) {
        return new Parcel(
                trackingNumber, sender, recipient, deliveryAddress, weight, newStatus, promisedDate);
    }
}
