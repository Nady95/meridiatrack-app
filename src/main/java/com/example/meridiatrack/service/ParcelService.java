package com.example.meridiatrack.service;

import com.example.meridiatrack.model.Parcel;
import com.example.meridiatrack.model.ParcelData;
import com.example.meridiatrack.model.ParcelHistory;
import com.example.meridiatrack.model.ParcelStatus;
import com.example.meridiatrack.model.TrackingEvent;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Gestion des colis et de leurs événements de suivi, persistés dans un fichier JSON.
 *
 * <p>Le fichier est chargé à la construction du service et réécrit entièrement à chaque
 * modification (fichier {@code .tmp}, puis renommage atomique). Toutes les méthodes publiques sont
 * {@code synchronized}. Si l'écriture échoue, la mémoire revient à son état précédent (colis et
 * événements), si bien qu'une opération réussit ou échoue en bloc.
 *
 * <p>La date et l'heure sont toujours lues via la {@link Clock} injectée. Ce service ne dépend
 * pas de MCP.
 */
@Service
public class ParcelService {

    /** RG-06 : poids minimal accepté, en kg (inclus). */
    static final double MIN_WEIGHT_KG = 0.1;
    /** RG-06 : poids maximal accepté, en kg (inclus). */
    static final double MAX_WEIGHT_KG = 30;
    /** RG-01 : plus grande séquence journalière ({@code NNNNNN}) d'un numéro de suivi. */
    static final int MAX_DAILY_SEQUENCE = 999_999;
    /** RG-02 : nombre d'échecs à partir duquel une nouvelle mise en livraison est refusée. */
    static final int MAX_FAILED_ATTEMPTS = 3;

    private static final String TRACKING_PREFIX = "MT-";
    private static final Pattern TRACKING_NUMBER = Pattern.compile("^MT-\\d{8}-\\d{6}$");

    /** Transitions autorisées (spec §4). DELIVERED et RETURNED sont finaux (ensemble vide). */
    private static final Map<ParcelStatus, Set<ParcelStatus>> TRANSITIONS = buildTransitions();

    /** Ordre chronologique des événements : horodatage, puis identifiant (ordre d'insertion). */
    private static final Comparator<TrackingEvent> EVENT_ORDER =
            Comparator.comparing(TrackingEvent::timestamp)
                    .thenComparingLong(TrackingEvent::id);

    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Path storageFile;
    private final Map<String, Parcel> parcels = new LinkedHashMap<>();
    private final List<TrackingEvent> events = new ArrayList<>();
    private long nextEventId = 1;

    /**
     * Construit le service et charge immédiatement le fichier de stockage s'il existe.
     *
     * @param objectMapper sérialiseur JSON (Jackson 3)
     * @param clock horloge utilisée pour la date du numéro de suivi et l'horodatage des événements
     * @param storagePath chemin du fichier JSON, relatif au répertoire de lancement (propriété
     *     {@code meridiatrack.storage.path}, par défaut {@code data/parcels.json})
     * @throws IllegalStateException si le fichier existe mais que son JSON est invalide, ou
     *     s'il contient un numéro de suivi mal formé ou en double
     * @throws java.io.UncheckedIOException si le fichier existe mais ne peut pas être lu
     */
    public ParcelService(
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${meridiatrack.storage.path:data/parcels.json}") String storagePath) {
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.storageFile = Path.of(storagePath).toAbsolutePath();
        load();
    }

    /**
     * Crée un colis au statut {@link ParcelStatus#CREATED}, avec un numéro de suivi attribué par
     * le système (RG-01), et enregistre son premier événement de suivi {@code CREATED}, sans lieu
     * (RG-05).
     *
     * <p>Ordre des contrôles : expéditeur, destinataire, adresse, poids présent, RG-06, date de
     * promesse présente puis valide. Les chaînes sont enregistrées après {@code strip()}.
     *
     * @param sender expéditeur, obligatoire
     * @param recipient destinataire, obligatoire
     * @param deliveryAddress adresse de livraison, obligatoire
     * @param weight poids en kg, entre 0,1 et 30 inclus (RG-06)
     * @param promisedDate date de promesse au format ISO {@code AAAA-MM-JJ}
     * @return le colis créé
     * @throws IllegalArgumentException si une entrée est absente ou invalide
     * @throws IllegalStateException si le nombre maximal de colis du jour est atteint (RG-01)
     */
    public synchronized Parcel createParcel(
            String sender,
            String recipient,
            String deliveryAddress,
            Double weight,
            String promisedDate) {
        requireText(sender, "L'expéditeur est obligatoire");
        requireText(recipient, "Le destinataire est obligatoire");
        requireText(deliveryAddress, "L'adresse de livraison est obligatoire");
        if (weight == null) {
            throw new IllegalArgumentException("Le poids est obligatoire");
        }
        double w = weight;
        if (!(w >= MIN_WEIGHT_KG && w <= MAX_WEIGHT_KG)) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "RG-06 : le poids %s kg est hors limites (0,1 à 30 kg)", formatNumber(w)));
        }
        LocalDate promised = parsePromisedDate(promisedDate);

        LocalDate today = LocalDate.now(clock);
        Parcel parcel = new Parcel(
                nextTrackingNumber(today),
                sender.strip(),
                recipient.strip(),
                deliveryAddress.strip(),
                w,
                ParcelStatus.CREATED,
                promised);

        long previousNextEventId = nextEventId;
        parcels.put(parcel.trackingNumber(), parcel);
        appendEvent(parcel.trackingNumber(), ParcelStatus.CREATED, null, null);
        saveOrRollback(() -> {
            parcels.remove(parcel.trackingNumber());
            removeEventsFrom(previousNextEventId);
        });
        return parcel;
    }

    /**
     * Fait passer un colis à un nouveau statut et enregistre l'événement de suivi correspondant,
     * horodaté par l'horloge (F-03, RG-05). Le colis et l'événement réussissent ou échouent
     * ensemble.
     *
     * <p>Ordre des contrôles : format du numéro, statut non nul, lieu, colis existant, table des
     * transitions (y compris X → X), puis RG-02.
     *
     * <p>RG-02 : les échecs sont comptés à partir des événements {@code FAILED_ATTEMPT} du colis.
     * Dès 3 échecs, FAILED_ATTEMPT → OUT_FOR_DELIVERY est refusé ; seul RETURNED reste possible.
     * Le retour n'est jamais automatique et FAILED_ATTEMPT → RETURNED est permis dès le 1er échec.
     *
     * @param trackingNumber numéro de suivi au format {@code MT-AAAAMMJJ-NNNNNN}
     * @param newStatus statut demandé, obligatoire
     * @param location lieu de l'événement, obligatoire (enregistré après {@code strip()})
     * @param comment commentaire facultatif ({@code null} s'il est absent ou blanc)
     * @return le colis mis à jour
     * @throws IllegalArgumentException si une entrée est invalide ou si le colis est introuvable
     * @throws IllegalStateException si la transition est interdite, ou si une nouvelle mise en
     *     livraison est demandée après 3 échecs ou plus (RG-02)
     */
    public synchronized Parcel changeStatus(
            String trackingNumber, ParcelStatus newStatus, String location, String comment) {
        requireValidTrackingNumber(trackingNumber);
        if (newStatus == null) {
            throw new IllegalArgumentException("Le nouveau statut est obligatoire");
        }
        requireText(location, "Le lieu est obligatoire");
        Parcel current = findParcel(trackingNumber);
        requireAllowedTransition(current, newStatus);
        requireDeliveryAttemptsLeft(current, newStatus);

        Parcel updated = current.withStatus(newStatus);
        String normalizedComment = comment == null || comment.isBlank() ? null : comment.strip();
        long previousNextEventId = nextEventId;
        parcels.put(trackingNumber, updated);
        appendEvent(trackingNumber, newStatus, location.strip(), normalizedComment);
        saveOrRollback(() -> {
            parcels.put(trackingNumber, current);
            removeEventsFrom(previousNextEventId);
        });
        return updated;
    }

    /**
     * Renvoie un colis et ses événements de suivi, triés par horodatage puis par identifiant
     * (F-02). Lecture seule : aucun événement n'est jamais modifié ni supprimé (RG-05).
     *
     * @param trackingNumber numéro de suivi au format {@code MT-AAAAMMJJ-NNNNNN}
     * @return l'historique, dont la liste d'événements est non modifiable
     * @throws IllegalArgumentException si le numéro est mal formé ou si le colis est introuvable
     */
    public synchronized ParcelHistory getHistory(String trackingNumber) {
        requireValidTrackingNumber(trackingNumber);
        Parcel parcel = findParcel(trackingNumber);
        List<TrackingEvent> parcelEvents = eventsOf(trackingNumber)
                .sorted(EVENT_ORDER)
                .toList();
        return new ParcelHistory(parcel, parcelEvents);
    }

    // ---------------------------------------------------------------- cycle de vie (spec §4)

    /** Refuse toute transition absente de la table, y compris vers le statut actuel. */
    private static void requireAllowedTransition(Parcel parcel, ParcelStatus newStatus) {
        ParcelStatus currentStatus = parcel.status();
        if (!TRANSITIONS.get(currentStatus).contains(newStatus)) {
            throw new IllegalStateException("Transition interdite pour le colis "
                    + parcel.trackingNumber() + " : " + currentStatus + " \u2192 " + newStatus);
        }
    }

    /**
     * RG-02 : après {@value #MAX_FAILED_ATTEMPTS} échecs ou plus, refuse une nouvelle mise en
     * livraison (FAILED_ATTEMPT → OUT_FOR_DELIVERY). Les échecs sont comptés à partir des
     * événements {@code FAILED_ATTEMPT} du colis. Ne fait jamais passer le colis à RETURNED.
     */
    private void requireDeliveryAttemptsLeft(Parcel parcel, ParcelStatus newStatus) {
        if (parcel.status() != ParcelStatus.FAILED_ATTEMPT
                || newStatus != ParcelStatus.OUT_FOR_DELIVERY) {
            return;
        }
        String trackingNumber = parcel.trackingNumber();
        long failedAttempts = eventsOf(trackingNumber)
                .filter(event -> event.status() == ParcelStatus.FAILED_ATTEMPT)
                .count();
        if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
            throw new IllegalStateException("RG-02 : le colis " + trackingNumber + " a atteint "
                    + failedAttempts + " tentatives échouées ; seul le retour à l'expéditeur"
                    + " (RETURNED) est possible");
        }
    }

    private static Map<ParcelStatus, Set<ParcelStatus>> buildTransitions() {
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
        table.replaceAll((status, targets) -> Collections.unmodifiableSet(targets));
        return Collections.unmodifiableMap(table);
    }

    // ---------------------------------------------------------------- numérotation (RG-01)

    /**
     * Calcule le prochain numéro du jour à partir des colis existants : plus grand {@code NNNNNN}
     * du jour + 1. Aucun compteur séparé : une création refusée ne consomme donc aucun numéro.
     */
    private String nextTrackingNumber(LocalDate day) {
        String prefix = TRACKING_PREFIX + day.format(DateTimeFormatter.BASIC_ISO_DATE) + "-";
        int maxSequence = parcels.keySet().stream()
                .filter(number -> number.startsWith(prefix))
                .mapToInt(number -> Integer.parseInt(number.substring(prefix.length())))
                .max()
                .orElse(0);
        if (maxSequence >= MAX_DAILY_SEQUENCE) {
            throw new IllegalStateException(
                    "RG-01 : le nombre maximal de colis pour le " + day + " est atteint ("
                            + MAX_DAILY_SEQUENCE + ")");
        }
        return String.format(Locale.ROOT, "%s%06d", prefix, maxSequence + 1);
    }

    // ---------------------------------------------------------------- événements (RG-05)

    /** Ajoute un événement horodaté par l'horloge et consomme un identifiant. */
    private void appendEvent(
            String trackingNumber, ParcelStatus status, String location, String comment) {
        events.add(new TrackingEvent(
                nextEventId++, trackingNumber, status, Instant.now(clock), location, comment));
    }

    /** Événements du colis donné, dans l'ordre de la liste interne (non trié). */
    private Stream<TrackingEvent> eventsOf(String trackingNumber) {
        return events.stream()
                .filter(event -> trackingNumber.equals(event.parcelTrackingNumber()));
    }

    /** Retour arrière : retire les événements ajoutés depuis {@code firstId} et rend leurs ids. */
    private void removeEventsFrom(long firstId) {
        events.removeIf(event -> event.id() >= firstId);
        nextEventId = firstId;
    }

    // ---------------------------------------------------------------- contrôles communs

    /**
     * Vérifie le format {@code MT-AAAAMMJJ-NNNNNN} (sensible à la casse). À appeler avant toute
     * recherche de colis.
     */
    private static void requireValidTrackingNumber(String trackingNumber) {
        if (!isWellFormed(trackingNumber)) {
            throw new IllegalArgumentException("Numéro de suivi mal formé : « "
                    + trackingNumber + " » (format attendu : MT-AAAAMMJJ-NNNNNN)");
        }
    }

    /** Indique si le numéro respecte {@code ^MT-\d{8}-\d{6}$} ; {@code null} est mal formé. */
    private static boolean isWellFormed(String trackingNumber) {
        return trackingNumber != null && TRACKING_NUMBER.matcher(trackingNumber).matches();
    }

    /** Recherche un colis dont le numéro a déjà été validé. */
    private Parcel findParcel(String trackingNumber) {
        Parcel parcel = parcels.get(trackingNumber);
        if (parcel == null) {
            throw new IllegalArgumentException("Colis introuvable : " + trackingNumber);
        }
        return parcel;
    }

    private static LocalDate parsePromisedDate(String promisedDate) {
        if (promisedDate == null || promisedDate.isBlank()) {
            throw new IllegalArgumentException("La date de promesse est obligatoire");
        }
        String value = promisedDate.strip();
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("La date de promesse « " + value
                    + " » est invalide (format attendu : AAAA-MM-JJ)", e);
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    /** Formate un nombre sans zéros superflus, avec un point décimal (« 30.5 », « 0.05 »). */
    private static String formatNumber(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return String.valueOf(value);
        }
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    // ---------------------------------------------------------------- persistance

    /**
     * Charge le fichier JSON s'il existe.
     *
     * <p>Chaque numéro de suivi chargé est contrôlé avec le format {@code MT-AAAAMMJJ-NNNNNN}
     * avant tout remplissage de la mémoire : au premier numéro mal formé ({@code null} compris)
     * ou en double, le chargement échoue, la mémoire reste vide et le démarrage est refusé. Le
     * fichier n'est jamais modifié.
     *
     * @throws UncheckedIOException si le fichier ne peut pas être lu
     * @throws IllegalStateException si son contenu JSON est invalide (Jackson 3 lève des
     *     exceptions non vérifiées, enveloppées ici pour nommer le fichier), ou si un numéro de
     *     suivi est mal formé ou présent deux fois
     */
    private void load() {
        if (Files.notExists(storageFile)) {
            return;
        }
        try (InputStream in = Files.newInputStream(storageFile)) {
            ParcelData data = objectMapper.readValue(in, ParcelData.class);
            Map<String, Parcel> loaded = new LinkedHashMap<>();
            for (Parcel parcel : data.parcels()) {
                String number = parcel.trackingNumber();
                if (!isWellFormed(number)) {
                    throw new IllegalStateException("Impossible de lire les colis " + storageFile
                            + " : numéro mal formé « " + number + " »");
                }
                if (loaded.putIfAbsent(number, parcel) != null) {
                    throw new IllegalStateException("Impossible de lire les colis " + storageFile
                            + " : numéro en double « " + number + " »");
                }
            }
            parcels.putAll(loaded);
            events.addAll(data.events());
            long maxId = events.stream().mapToLong(TrackingEvent::id).max().orElse(0);
            nextEventId = maxId + 1;
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "Impossible de lire les colis " + storageFile, e);
        } catch (JacksonException e) {
            throw new IllegalStateException(
                    "Impossible de lire les colis " + storageFile, e);
        }
    }

    /** Enregistre l'état courant ; en cas d'échec, exécute {@code rollback} puis relance. */
    private void saveOrRollback(Runnable rollback) {
        try {
            save();
        } catch (RuntimeException e) {
            rollback.run();
            throw e;
        }
    }

    /**
     * Écrit dans un fichier temporaire puis le renomme, pour ne jamais laisser un JSON tronqué.
     *
     * @throws UncheckedIOException si l'écriture ou le renommage échoue
     * @throws IllegalStateException si la sérialisation JSON échoue
     */
    private void save() {
        try {
            Path parent = storageFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = storageFile.resolveSibling(storageFile.getFileName() + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                List<TrackingEvent> byId = events.stream()
                        .sorted(Comparator.comparingLong(TrackingEvent::id))
                        .toList();
                ParcelData snapshot = new ParcelData(List.copyOf(parcels.values()), byId);
                objectMapper.writerWithDefaultPrettyPrinter().writeValue(out, snapshot);
            }
            Files.move(tmp, storageFile,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "Impossible d'enregistrer les colis " + storageFile, e);
        } catch (JacksonException e) {
            throw new IllegalStateException(
                    "Impossible d'enregistrer les colis " + storageFile, e);
        }
    }
}
