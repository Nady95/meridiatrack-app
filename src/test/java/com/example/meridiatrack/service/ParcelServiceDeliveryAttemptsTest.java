package com.example.meridiatrack.service;

import static com.example.meridiatrack.support.ParcelLifecycle.bringTo;
import static com.example.meridiatrack.support.TestParcelServices.newService;
import static com.example.meridiatrack.support.TestParcelServices.readStorage;
import static com.example.meridiatrack.support.TestParcelServices.storageFile;
import static com.example.meridiatrack.support.TestParcelServices.writeStorage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.meridiatrack.model.Parcel;
import com.example.meridiatrack.model.ParcelHistory;
import com.example.meridiatrack.model.ParcelStatus;
import com.example.meridiatrack.model.TrackingEvent;
import com.example.meridiatrack.support.MutableClock;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Story 28 : limiter les tentatives de livraison à 3 échecs (F-03, RG-02, RG-05).
 *
 * <p>Couvre 28-CA1 à 28-CA5, puis les cas limites : 2ᵉ échec, 3ᵉ échec suivi de RETURNED,
 * échecs d'autres colis non comptés, compteur correct après rechargement du fichier, et contrôle
 * de la table des transitions avant RG-02 (sprint §2). Après chaque refus, on vérifie que le
 * statut, les événements et le fichier sont inchangés.
 */
class ParcelServiceDeliveryAttemptsTest {

    // Données fictives reprises des critères d'acceptation.
    private static final String SENDER = "Atelier Brindille";
    private static final String RECIPIENT = "Camille Roux";
    private static final String ADDRESS = "12 rue des Lilas, 69003 Lyon";
    private static final double WEIGHT = 2.5;
    private static final String PROMISED = "2026-12-21";

    /** Colis des critères 28-CA1 et 28-CA3 : le 7ᵉ colis créé le 2026-12-18. */
    private static final String N7 = "MT-20261218-000007";
    private static final String N6 = "MT-20261218-000006";
    private static final String LILAS = "12 rue des Lilas, 69003 Lyon";
    private static final String GERLAND = "Agence Lyon Gerland";
    private static final String REFUSAL = "Refus du destinataire";

    private static final LocalDate DAY_18 = LocalDate.of(2026, 12, 18);

    @TempDir
    Path tempDir;

    MutableClock clock;
    ParcelService service;

    @BeforeEach
    void setUp() {
        clock = MutableClock.at(DAY_18);
        service = newService(tempDir, clock);
        // Crée les colis 000001 à 000007 : le dernier est celui des critères.
        Parcel last = null;
        for (int i = 0; i < 7; i++) {
            last = service.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, PROMISED);
        }
        assertThat(last.trackingNumber()).isEqualTo(N7);
    }

    // ------------------------------------------------------------------------------------ CA1

    @Nested
    @DisplayName("28-CA1 : 1 échec, nouvelle tentative OUT_FOR_DELIVERY acceptée")
    class Ca1RetryAfterOneFailure {

        @Test
        void ca1_unEchec_outForDeliveryAccepte_avecEvenement() {
            failTimes(N7, 1);
            assertThat(failedAttempts(N7)).isEqualTo(1);
            clock.advance(Duration.ofHours(20));

            Parcel updated = service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null);

            assertThat(updated.status()).isEqualTo(ParcelStatus.OUT_FOR_DELIVERY);
            ParcelHistory history = service.getHistory(N7);
            assertThat(history.parcel().status()).isEqualTo(ParcelStatus.OUT_FOR_DELIVERY);
            TrackingEvent last = lastEvent(history);
            assertThat(last.status()).isEqualTo(ParcelStatus.OUT_FOR_DELIVERY);
            assertThat(last.location()).isEqualTo(GERLAND);
            assertThat(last.timestamp()).isEqualTo(clock.instant());
            assertThat(history.events()).extracting(TrackingEvent::status).containsExactly(
                    ParcelStatus.CREATED, ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT,
                    ParcelStatus.OUT_FOR_DELIVERY, ParcelStatus.FAILED_ATTEMPT,
                    ParcelStatus.OUT_FOR_DELIVERY);
            assertThat(readStorage(tempDir).parcels()).contains(updated);
        }
    }

    // ------------------------------------------------------------------------------------ CA2

    @Nested
    @DisplayName("28-CA2 : 1 échec, RETURNED avec « Refus du destinataire » accepté")
    class Ca2ReturnAfterOneFailure {

        @Test
        void ca2_unEchec_returnedAccepte_avecCommentaire() {
            failTimes(N7, 1);
            assertThat(failedAttempts(N7)).isEqualTo(1);

            Parcel updated = service.changeStatus(N7, ParcelStatus.RETURNED, LILAS, REFUSAL);

            assertThat(updated.status()).isEqualTo(ParcelStatus.RETURNED);
            ParcelHistory history = service.getHistory(N7);
            assertThat(history.parcel().status()).isEqualTo(ParcelStatus.RETURNED);
            TrackingEvent last = lastEvent(history);
            assertThat(last.status()).isEqualTo(ParcelStatus.RETURNED);
            assertThat(last.location()).isEqualTo(LILAS);
            assertThat(last.comment()).isEqualTo(REFUSAL);
            assertThat(last.timestamp()).isEqualTo(clock.instant());
            TrackingEvent storedLast = readStorage(tempDir).events().stream()
                    .filter(e -> N7.equals(e.parcelTrackingNumber()))
                    .reduce((a, b) -> b).orElseThrow();
            assertThat(storedLast).isEqualTo(last);
        }
    }

    // ------------------------------------------------------------------------------------ CA3

    @Nested
    @DisplayName("28-CA3 : 3 échecs, OUT_FOR_DELIVERY refusé (RG-02), rien de modifié")
    class Ca3RefusedAfterThreeFailures {

        @Test
        void ca3_troisEchecs_outForDeliveryRefuse_rg02EtNombre() throws IOException {
            failTimes(N7, 3);
            assertThat(failedAttempts(N7)).isEqualTo(3);
            Snapshot before = snapshot(N7);

            assertThatThrownBy(() ->
                    service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("RG-02")
                    .hasMessageContaining(N7)
                    .hasMessageContaining("3")
                    .hasMessageNotContaining("Transition interdite");

            assertThat(service.getHistory(N7).parcel().status())
                    .isEqualTo(ParcelStatus.FAILED_ATTEMPT);
            assertUnchanged(before);
        }

        @Test
        void ca3_messageDeLExempleDuCritere() {
            failTimes(N7, 3);

            // Le critère donne ce message « par exemple » : on le vérifie à titre informatif,
            // les assertions contractuelles portant sur « RG-02 » et le nombre 3 (test ci-dessus).
            assertThatThrownBy(() ->
                    service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null))
                    .hasMessage("RG-02 : le colis MT-20261218-000007 a atteint 3 tentatives "
                            + "échouées ; seul le retour à l'expéditeur (RETURNED) est possible");
        }

        @Test
        void ca3_refusRepete_neConsommeAucunIdentifiantDEvenement() {
            failTimes(N7, 3);
            long lastId = lastEvent(service.getHistory(N7)).id();
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() ->
                        service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null))
                        .isInstanceOf(IllegalStateException.class);
            }

            service.changeStatus(N7, ParcelStatus.RETURNED, LILAS, REFUSAL);

            assertThat(lastEvent(service.getHistory(N7)).id()).isEqualTo(lastId + 1);
        }

        @Test
        void ca3_plusDeTroisEchecs_dansUnFichierPrecharge_refuseAvecLeNombreReel()
                throws IOException {
            // « 3 ou plus » : un fichier peut contenir 4 échecs (données fictives).
            writeStorage(tempDir, preloadedWithFailures(N7, 4));
            service = newService(tempDir, clock);
            Snapshot before = snapshot(N7);

            assertThatThrownBy(() ->
                    service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("RG-02")
                    .hasMessageContaining("4");

            assertUnchanged(before);
        }
    }

    // ------------------------------------------------------------------------------------ CA4

    @Nested
    @DisplayName("28-CA4 : 3ᵉ échec sans retour automatique, puis RETURNED accepté")
    class Ca4NoAutomaticReturn {

        @Test
        void ca4_troisiemeEchec_statutResteFailedAttempt_puisReturnedAccepte() {
            Parcel afterThird = failTimes(N7, 3);

            assertThat(afterThird.status()).isEqualTo(ParcelStatus.FAILED_ATTEMPT);
            ParcelHistory history = service.getHistory(N7);
            assertThat(history.parcel().status()).isEqualTo(ParcelStatus.FAILED_ATTEMPT);
            assertThat(lastEvent(history).status()).isEqualTo(ParcelStatus.FAILED_ATTEMPT);
            assertThat(history.events()).extracting(TrackingEvent::status)
                    .doesNotContain(ParcelStatus.RETURNED);
            assertThat(failedAttempts(N7)).isEqualTo(3);
            // Pas de retour automatique non plus dans le fichier ni après rechargement.
            assertThat(newService(tempDir, clock).getHistory(N7)).isEqualTo(history);

            clock.advance(Duration.ofHours(1));
            Parcel returned = service.changeStatus(N7, ParcelStatus.RETURNED, LILAS, REFUSAL);

            assertThat(returned.status()).isEqualTo(ParcelStatus.RETURNED);
            ParcelHistory after = service.getHistory(N7);
            assertThat(after.parcel().status()).isEqualTo(ParcelStatus.RETURNED);
            assertThat(after.events()).hasSize(history.events().size() + 1);
            TrackingEvent last = lastEvent(after);
            assertThat(last.status()).isEqualTo(ParcelStatus.RETURNED);
            assertThat(last.comment()).isEqualTo(REFUSAL);
            assertThat(last.timestamp()).isEqualTo(clock.instant());
        }
    }

    // ------------------------------------------------------------------------------------ CA5

    @Nested
    @DisplayName("28-CA5 : RETURNED → OUT_FOR_DELIVERY, message exact « Transition interdite »")
    class Ca5FromReturned {

        @Test
        void ca5_returnedVersOutForDelivery_messageExact() throws IOException {
            failTimes(N7, 1);
            service.changeStatus(N7, ParcelStatus.RETURNED, LILAS, REFUSAL);
            Snapshot before = snapshot(N7);

            assertThatThrownBy(() ->
                    service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Transition interdite pour le colis MT-20261218-000007 : "
                            + "RETURNED \u2192 OUT_FOR_DELIVERY");

            assertUnchanged(before);
        }

        @Test
        void ca5_returnedApresTroisEchecs_toujoursTransitionInterditeEtPasRg02()
                throws IOException {
            failTimes(N7, 3);
            service.changeStatus(N7, ParcelStatus.RETURNED, LILAS, REFUSAL);
            Snapshot before = snapshot(N7);

            assertThatThrownBy(() ->
                    service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Transition interdite pour le colis MT-20261218-000007 : "
                            + "RETURNED \u2192 OUT_FOR_DELIVERY");

            assertUnchanged(before);
        }
    }

    // ------------------------------------------------------------------------- cas limites

    @Nested
    @DisplayName("Cas limites de RG-02")
    class EdgeCases {

        @Test
        void deuxiemeEchec_nouvelleTentativeEncoreAcceptee() {
            failTimes(N7, 2);
            assertThat(failedAttempts(N7)).isEqualTo(2);

            Parcel updated = service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null);

            assertThat(updated.status()).isEqualTo(ParcelStatus.OUT_FOR_DELIVERY);
            assertThat(lastEvent(service.getHistory(N7)).status())
                    .isEqualTo(ParcelStatus.OUT_FOR_DELIVERY);
            // Cette 3ᵉ tentative peut encore échouer, ce qui atteint la limite.
            service.changeStatus(N7, ParcelStatus.FAILED_ATTEMPT, LILAS, null);
            assertThat(failedAttempts(N7)).isEqualTo(3);
        }

        @Test
        void troisiemeEchec_returnedAccepte() {
            failTimes(N7, 3);

            Parcel returned = service.changeStatus(N7, ParcelStatus.RETURNED, LILAS, null);

            assertThat(returned.status()).isEqualTo(ParcelStatus.RETURNED);
            assertThat(readStorage(tempDir).parcels()).contains(returned);
        }

        @Test
        void echecsDAutresColis_neComptentPas() {
            // Le colis 000006 accumule 3 échecs, entrelacés avec 2 échecs du colis 000007.
            bringTo(service, N6, ParcelStatus.OUT_FOR_DELIVERY);
            bringTo(service, N7, ParcelStatus.OUT_FOR_DELIVERY);
            service.changeStatus(N6, ParcelStatus.FAILED_ATTEMPT, LILAS, null);
            service.changeStatus(N7, ParcelStatus.FAILED_ATTEMPT, LILAS, null);
            service.changeStatus(N6, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null);
            service.changeStatus(N6, ParcelStatus.FAILED_ATTEMPT, LILAS, null);
            service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null);
            service.changeStatus(N7, ParcelStatus.FAILED_ATTEMPT, LILAS, null);
            service.changeStatus(N6, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null);
            service.changeStatus(N6, ParcelStatus.FAILED_ATTEMPT, LILAS, null);
            assertThat(failedAttempts(N6)).isEqualTo(3);
            assertThat(failedAttempts(N7)).isEqualTo(2);
            long totalFailures = readStorage(tempDir).events().stream()
                    .filter(e -> e.status() == ParcelStatus.FAILED_ATTEMPT).count();
            assertThat(totalFailures).isEqualTo(5);

            // 000007 n'a que 2 échecs : accepté. 000006 en a 3 : refusé.
            Parcel n7 = service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null);
            assertThat(n7.status()).isEqualTo(ParcelStatus.OUT_FOR_DELIVERY);
            assertThatThrownBy(() ->
                    service.changeStatus(N6, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("RG-02")
                    .hasMessageContaining(N6)
                    .hasMessageContaining("3");
        }

        @Test
        void echecsDAutresColis_neComptentPas_fichierPrecharge() {
            // 000006 : 5 échecs dans le fichier ; 000007 : 1 seul échec.
            writeStorage(tempDir, """
                    {"parcels": [%s, %s],
                     "events": [%s]}
                    """.formatted(
                    parcelJson(N6), parcelJson(N7),
                    String.join(",", failureEvents(N6, 5, 1),
                            failureEvents(N7, 1, 100))));
            service = newService(tempDir, clock);

            Parcel n7 = service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null);

            assertThat(n7.status()).isEqualTo(ParcelStatus.OUT_FOR_DELIVERY);
        }

        @Test
        void compteurCorrectApresRechargementDuFichier() throws IOException {
            failTimes(N7, 3);
            // Le fichier contient bien les 3 échecs.
            assertThat(readStorage(tempDir).events()).filteredOn(e ->
                    N7.equals(e.parcelTrackingNumber())
                            && e.status() == ParcelStatus.FAILED_ATTEMPT).hasSize(3);

            // Nouveau service sur le même fichier : le compteur est reconstitué.
            service = newService(tempDir, clock);
            Snapshot before = snapshot(N7);
            assertThat(before.history().parcel().status()).isEqualTo(ParcelStatus.FAILED_ATTEMPT);

            assertThatThrownBy(() ->
                    service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("RG-02")
                    .hasMessageContaining("3");

            assertUnchanged(before);
            // RETURNED reste possible après rechargement.
            assertThat(service.changeStatus(N7, ParcelStatus.RETURNED, LILAS, REFUSAL).status())
                    .isEqualTo(ParcelStatus.RETURNED);
        }

        @Test
        void compteurApresRechargement_deuxEchecs_tentativeEncoreAcceptee() {
            failTimes(N7, 2);

            service = newService(tempDir, clock);

            assertThat(service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null)
                    .status()).isEqualTo(ParcelStatus.OUT_FOR_DELIVERY);
        }

        /**
         * Après 3 échecs, toute cible hors table (y compris FAILED_ATTEMPT → FAILED_ATTEMPT) donne
         * « Transition interdite », jamais RG-02 : la table est contrôlée avant RG-02.
         */
        @ParameterizedTest(name = "FAILED_ATTEMPT → {0} après 3 échecs : Transition interdite")
        @EnumSource(value = ParcelStatus.class,
                names = {"CREATED", "PICKED_UP", "IN_TRANSIT", "DELIVERED", "FAILED_ATTEMPT"})
        void tableDesTransitionsControleeAvantRg02(ParcelStatus target) throws IOException {
            failTimes(N7, 3);
            Snapshot before = snapshot(N7);

            assertThatThrownBy(() -> service.changeStatus(N7, target, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Transition interdite pour le colis " + N7 + " : "
                            + "FAILED_ATTEMPT \u2192 " + target)
                    .hasMessageNotContaining("RG-02");

            assertUnchanged(before);
        }

        @Test
        void entreesControleesAvantRg02() throws IOException {
            failTimes(N7, 3);
            Snapshot before = snapshot(N7);

            assertThatThrownBy(() ->
                    service.changeStatus(N7, ParcelStatus.OUT_FOR_DELIVERY, " ", null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Le lieu est obligatoire");

            assertUnchanged(before);
        }
    }

    // ------------------------------------------------------------------------------ helpers

    /**
     * Amène le colis (au statut CREATED) à {@code failures} échecs : CREATED jusqu'à
     * OUT_FOR_DELIVERY, puis alternance FAILED_ATTEMPT / OUT_FOR_DELIVERY, en terminant sur
     * FAILED_ATTEMPT. L'horloge avance d'une heure entre chaque tentative.
     *
     * @return le colis au statut FAILED_ATTEMPT
     */
    private Parcel failTimes(String trackingNumber, int failures) {
        bringTo(service, trackingNumber, ParcelStatus.OUT_FOR_DELIVERY);
        Parcel parcel = null;
        for (int i = 1; i <= failures; i++) {
            if (i > 1) {
                clock.advance(Duration.ofHours(1));
                service.changeStatus(trackingNumber, ParcelStatus.OUT_FOR_DELIVERY, GERLAND, null);
            }
            clock.advance(Duration.ofHours(1));
            parcel = service.changeStatus(
                    trackingNumber, ParcelStatus.FAILED_ATTEMPT, LILAS, "Destinataire absent");
        }
        return parcel;
    }

    private long failedAttempts(String trackingNumber) {
        return service.getHistory(trackingNumber).events().stream()
                .filter(e -> e.status() == ParcelStatus.FAILED_ATTEMPT).count();
    }

    private static TrackingEvent lastEvent(ParcelHistory history) {
        List<TrackingEvent> events = history.events();
        return events.get(events.size() - 1);
    }

    private static String parcelJson(String trackingNumber) {
        return """
                {"trackingNumber": "%s", "sender": "%s", "recipient": "%s",
                 "deliveryAddress": "%s", "weight": 2.5, "status": "FAILED_ATTEMPT",
                 "promisedDate": "2026-12-21"}""".formatted(
                trackingNumber, SENDER, RECIPIENT, ADDRESS);
    }

    /** Fichier préchargé avec un seul colis au statut FAILED_ATTEMPT et {@code failures} échecs. */
    private static String preloadedWithFailures(String trackingNumber, int failures) {
        return """
                {"parcels": [%s],
                 "events": [%s]}
                """.formatted(parcelJson(trackingNumber),
                failureEvents(trackingNumber, failures, 1));
    }

    /**
     * Événements JSON d'un colis : CREATED, PICKED_UP, IN_TRANSIT, puis {@code failures} fois
     * OUT_FOR_DELIVERY / FAILED_ATTEMPT. Identifiants à partir de {@code firstId}.
     */
    private static String failureEvents(String trackingNumber, int failures, long firstId) {
        List<ParcelStatus> statuses = new java.util.ArrayList<>(List.of(
                ParcelStatus.CREATED, ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT));
        for (int i = 0; i < failures; i++) {
            statuses.add(ParcelStatus.OUT_FOR_DELIVERY);
            statuses.add(ParcelStatus.FAILED_ATTEMPT);
        }
        StringBuilder json = new StringBuilder();
        for (int i = 0; i < statuses.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            String location = statuses.get(i) == ParcelStatus.CREATED
                    ? "null" : "\"" + GERLAND + "\"";
            json.append("""
                    {"id": %d, "parcelTrackingNumber": "%s", "status": "%s",
                     "timestamp": "2026-12-18T%02d:00:00Z", "location": %s, "comment": null}"""
                    .formatted(firstId + i, trackingNumber, statuses.get(i), i, location));
        }
        return json.toString();
    }

    /** État observable avant une opération : historique du colis et contenu brut du fichier. */
    private record Snapshot(String trackingNumber, ParcelHistory history, String fileContent) {
    }

    private Snapshot snapshot(String trackingNumber) throws IOException {
        return new Snapshot(trackingNumber, service.getHistory(trackingNumber),
                Files.readString(storageFile(tempDir)));
    }

    /**
     * Vérifie que rien n'a changé : statut et événements en mémoire, fichier JSON identique
     * octet pour octet, aucun {@code .tmp}, et un rechargement redonne le même historique.
     */
    private void assertUnchanged(Snapshot before) {
        ParcelHistory now = service.getHistory(before.trackingNumber());
        assertThat(now.parcel()).isEqualTo(before.history().parcel());
        assertThat(now.events()).isEqualTo(before.history().events());
        try {
            assertThat(Files.readString(storageFile(tempDir))).isEqualTo(before.fileContent());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        assertThat(tempDir.resolve("parcels.json.tmp")).doesNotExist();
        assertThat(newService(tempDir, clock).getHistory(before.trackingNumber()))
                .isEqualTo(before.history());
    }
}
