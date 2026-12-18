package com.example.meridiatrack.support;

import com.example.meridiatrack.model.Parcel;
import com.example.meridiatrack.model.ParcelStatus;
import com.example.meridiatrack.service.ParcelService;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Outils de test du cycle de vie d'un colis : table de référence des transitions (spec §4),
 * écrite indépendamment du code de production, et chemins valides pour amener un colis
 * {@code CREATED} à un statut donné avec {@link ParcelService#changeStatus}.
 *
 * <p>Les chemins ne comptent jamais plus d'un échec (FAILED_ATTEMPT), pour rester hors de RG-02.
 */
public final class ParcelLifecycle {

    /** Lieu fictif utilisé par défaut pour les étapes intermédiaires. */
    public static final String DEFAULT_LOCATION = "Plateforme fictive Test";

    /** Les 7 transitions autorisées (spec §4). DELIVERED et RETURNED sont finaux. */
    public static final Map<ParcelStatus, Set<ParcelStatus>> ALLOWED = allowed();

    /** Chemin le plus court depuis CREATED pour atteindre chaque statut. */
    public static final Map<ParcelStatus, List<ParcelStatus>> PATHS = paths();

    private ParcelLifecycle() {
    }

    public static boolean isAllowed(ParcelStatus from, ParcelStatus to) {
        return ALLOWED.get(from).contains(to);
    }

    /**
     * Amène le colis (au statut CREATED) jusqu'à {@code target} en enchaînant les transitions
     * valides, avec {@link #DEFAULT_LOCATION} et sans commentaire.
     *
     * @return le colis au statut {@code target}
     */
    public static Parcel bringTo(ParcelService service, String trackingNumber, ParcelStatus target) {
        Parcel parcel = service.getHistory(trackingNumber).parcel();
        for (ParcelStatus step : PATHS.get(target)) {
            parcel = service.changeStatus(trackingNumber, step, DEFAULT_LOCATION, null);
        }
        return parcel;
    }

    private static Map<ParcelStatus, Set<ParcelStatus>> allowed() {
        Map<ParcelStatus, Set<ParcelStatus>> table = new EnumMap<>(ParcelStatus.class);
        table.put(ParcelStatus.CREATED, EnumSet.of(ParcelStatus.PICKED_UP));
        table.put(ParcelStatus.PICKED_UP, EnumSet.of(ParcelStatus.IN_TRANSIT));
        table.put(ParcelStatus.IN_TRANSIT, EnumSet.of(ParcelStatus.OUT_FOR_DELIVERY));
        table.put(ParcelStatus.OUT_FOR_DELIVERY,
                EnumSet.of(ParcelStatus.DELIVERED, ParcelStatus.FAILED_ATTEMPT));
        table.put(ParcelStatus.FAILED_ATTEMPT,
                EnumSet.of(ParcelStatus.OUT_FOR_DELIVERY, ParcelStatus.RETURNED));
        table.put(ParcelStatus.DELIVERED, EnumSet.noneOf(ParcelStatus.class));
        table.put(ParcelStatus.RETURNED, EnumSet.noneOf(ParcelStatus.class));
        return Map.copyOf(table);
    }

    private static Map<ParcelStatus, List<ParcelStatus>> paths() {
        List<ParcelStatus> toOut = List.of(
                ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT, ParcelStatus.OUT_FOR_DELIVERY);
        Map<ParcelStatus, List<ParcelStatus>> paths = new EnumMap<>(ParcelStatus.class);
        paths.put(ParcelStatus.CREATED, List.of());
        paths.put(ParcelStatus.PICKED_UP, List.of(ParcelStatus.PICKED_UP));
        paths.put(ParcelStatus.IN_TRANSIT,
                List.of(ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT));
        paths.put(ParcelStatus.OUT_FOR_DELIVERY, toOut);
        paths.put(ParcelStatus.DELIVERED, append(toOut, ParcelStatus.DELIVERED));
        paths.put(ParcelStatus.FAILED_ATTEMPT, append(toOut, ParcelStatus.FAILED_ATTEMPT));
        paths.put(ParcelStatus.RETURNED,
                append(append(toOut, ParcelStatus.FAILED_ATTEMPT), ParcelStatus.RETURNED));
        return Map.copyOf(paths);
    }

    private static List<ParcelStatus> append(List<ParcelStatus> list, ParcelStatus status) {
        List<ParcelStatus> copy = new java.util.ArrayList<>(list);
        copy.add(status);
        return List.copyOf(copy);
    }
}
