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
import com.example.meridiatrack.support.ParcelLifecycle;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Story 26 : faire évoluer le statut d'un colis selon son cycle de vie (F-03, RG-05).
 *
 * <p>Couvre 26-CA1 à 26-CA5, la matrice complète 7×7 des transitions, la validation des
 * entrées et l'ordre des contrôles (sprint §2). Après chaque refus, on vérifie que le statut,
 * les événements (via {@code getHistory}) et le fichier sont inchangés. RG-02 n'est pas testé
 * ici (T-13) : aucun scénario n'enchaîne plus de 2 échecs sur un même colis.
 */
class ParcelServiceStatusTest {

    // Données fictives reprises des critères d'acceptation.
    private static final String SENDER = "Atelier Brindille";
    private static final String RECIPIENT = "Camille Roux";
    private static final String ADDRESS = "12 rue des Lilas, 69003 Lyon";
    private static final double WEIGHT = 2.5;
    private static final String PROMISED = "2026-12-21";

    private static final String FIRST = "MT-20261218-000001";
    private static final String UNKNOWN = "MT-20261218-999999";
    private static final String GERLAND = "Agence Lyon Gerland";
    private static final String PICKUP_COMMENT = "Enlèvement chez l'expéditeur";

    private static final LocalDate DAY_18 = LocalDate.of(2026, 12, 18);

    @TempDir
    Path tempDir;

    MutableClock clock;
    ParcelService service;

    @BeforeEach
    void setUp() {
        clock = MutableClock.at(DAY_18);
        service = newService(tempDir, clock);
    }

    private Parcel createValid() {
        return service.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, PROMISED);
    }

    // ------------------------------------------------------------------------------------ CA1

    @Nested
    @DisplayName("26-CA1 : CREATED → PICKED_UP avec lieu, commentaire et horodatage système")
    class Ca1CreatedToPickedUp {

        @Test
        void ca1_createdVersPickedUp_colisMisAJourRenvoye() {
            Parcel created = createValid();
            assertThat(created.trackingNumber()).isEqualTo(FIRST);

            Parcel updated = service.changeStatus(
                    FIRST, ParcelStatus.PICKED_UP, GERLAND, PICKUP_COMMENT);

            assertThat(updated).isEqualTo(created.withStatus(ParcelStatus.PICKED_UP));
            assertThat(service.getHistory(FIRST).parcel()).isEqualTo(updated);
        }

        @Test
        void ca1_evenementCree_avecStatutLieuCommentaireEtHorodatageDeLHorloge() {
            createValid();
            clock.advance(Duration.ofHours(2));
            Instant now = clock.instant();

            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, PICKUP_COMMENT);

            List<TrackingEvent> events = service.getHistory(FIRST).events();
            assertThat(events).hasSize(2);
            TrackingEvent event = events.get(1);
            assertThat(event.id()).isEqualTo(2L);
            assertThat(event.parcelTrackingNumber()).isEqualTo(FIRST);
            assertThat(event.status()).isEqualTo(ParcelStatus.PICKED_UP);
            assertThat(event.location()).isEqualTo(GERLAND);
            assertThat(event.comment()).isEqualTo(PICKUP_COMMENT);
            assertThat(event.timestamp()).isEqualTo(now);
        }

        @Test
        void ca1_colisEtEvenement_persistesDansLeFichier() {
            createValid();
            Parcel updated = service.changeStatus(
                    FIRST, ParcelStatus.PICKED_UP, GERLAND, PICKUP_COMMENT);

            var stored = readStorage(tempDir);
            assertThat(stored.parcels()).containsExactly(updated);
            assertThat(stored.events()).extracting(TrackingEvent::status)
                    .containsExactly(ParcelStatus.CREATED, ParcelStatus.PICKED_UP);
            assertThat(stored.events().get(1).location()).isEqualTo(GERLAND);
            assertThat(stored.events().get(1).comment()).isEqualTo(PICKUP_COMMENT);
            assertThat(tempDir.resolve("parcels.json.tmp")).doesNotExist();
        }

        @Test
        void ca1_lieuEtCommentaire_nettoyes() {
            createValid();

            service.changeStatus(
                    FIRST, ParcelStatus.PICKED_UP, "  " + GERLAND + "\t", " " + PICKUP_COMMENT + " ");

            TrackingEvent event = service.getHistory(FIRST).events().get(1);
            assertThat(event.location()).isEqualTo(GERLAND);
            assertThat(event.comment()).isEqualTo(PICKUP_COMMENT);
        }

        @ParameterizedTest(name = "commentaire [{0}] enregistré comme null")
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t"})
        void ca1_commentaireAbsentOuBlanc_enregistreCommeNull(String comment) {
            createValid();

            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, comment);

            assertThat(service.getHistory(FIRST).events().get(1).comment()).isNull();
        }
    }

    // ------------------------------------------------------------------------------------ CA2

    @Nested
    @DisplayName("26-CA2 : OUT_FOR_DELIVERY → FAILED_ATTEMPT et OUT_FOR_DELIVERY → DELIVERED")
    class Ca2FromOutForDelivery {

        private static final String LILAS = "12 rue des Lilas, 69003 Lyon";

        @Test
        void ca2_outForDeliveryVersFailedAttempt_accepteAvecEvenement() {
            createValid();
            bringTo(service, FIRST, ParcelStatus.OUT_FOR_DELIVERY);
            clock.advance(Duration.ofMinutes(30));

            Parcel updated = service.changeStatus(
                    FIRST, ParcelStatus.FAILED_ATTEMPT, LILAS, "Destinataire absent");

            assertThat(updated.status()).isEqualTo(ParcelStatus.FAILED_ATTEMPT);
            ParcelHistory history = service.getHistory(FIRST);
            assertThat(history.parcel().status()).isEqualTo(ParcelStatus.FAILED_ATTEMPT);
            TrackingEvent last = history.events().get(history.events().size() - 1);
            assertThat(last.status()).isEqualTo(ParcelStatus.FAILED_ATTEMPT);
            assertThat(last.location()).isEqualTo(LILAS);
            assertThat(last.comment()).isEqualTo("Destinataire absent");
            assertThat(last.timestamp()).isEqualTo(clock.instant());
            assertThat(history.events()).hasSize(5);
        }

        @Test
        void ca2_outForDeliveryVersDelivered_accepteAvecEvenement() {
            createValid();
            bringTo(service, FIRST, ParcelStatus.OUT_FOR_DELIVERY);

            Parcel updated = service.changeStatus(FIRST, ParcelStatus.DELIVERED, LILAS, null);

            assertThat(updated.status()).isEqualTo(ParcelStatus.DELIVERED);
            ParcelHistory history = service.getHistory(FIRST);
            assertThat(history.events()).extracting(TrackingEvent::status).containsExactly(
                    ParcelStatus.CREATED, ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT,
                    ParcelStatus.OUT_FOR_DELIVERY, ParcelStatus.DELIVERED);
            assertThat(readStorage(tempDir).parcels()).containsExactly(updated);
        }
    }

    // ------------------------------------------------------------------------------------ CA3

    @Nested
    @DisplayName("26-CA3 : DELIVERED → IN_TRANSIT refusé, rien de modifié")
    class Ca3FromDelivered {

        private static final String N42 = "MT-20261218-000042";

        @Test
        void ca3_deliveredVersInTransit_messageExactEtRienDeModifie() throws IOException {
            // Colis fictif MT-20261218-000042 préchargé au statut CREATED, puis livré.
            writeStorage(tempDir, """
                    {"parcels": [
                      {"trackingNumber": "%s", "sender": "%s", "recipient": "%s",
                       "deliveryAddress": "%s", "weight": 2.5, "status": "CREATED",
                       "promisedDate": "2026-12-21"}],
                     "events": [
                      {"id": 1, "parcelTrackingNumber": "%s", "status": "CREATED",
                       "timestamp": "2026-12-18T08:00:00Z", "location": null, "comment": null}]}
                    """.formatted(N42, SENDER, RECIPIENT, ADDRESS, N42));
            service = newService(tempDir, clock);
            bringTo(service, N42, ParcelStatus.DELIVERED);
            Snapshot before = snapshot(N42);
            assertThat(before.history().parcel().status()).isEqualTo(ParcelStatus.DELIVERED);

            assertThatThrownBy(() ->
                    service.changeStatus(N42, ParcelStatus.IN_TRANSIT, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Transition interdite pour le colis MT-20261218-000042 : "
                            + "DELIVERED \u2192 IN_TRANSIT");

            assertUnchanged(before);
        }

        @ParameterizedTest(name = "{0} est final : aucune transition possible")
        @EnumSource(value = ParcelStatus.class, names = {"DELIVERED", "RETURNED"})
        void ca3_aucuneTransitionDepuisUnStatutFinal(ParcelStatus finalStatus) throws IOException {
            createValid();
            bringTo(service, FIRST, finalStatus);
            Snapshot before = snapshot(FIRST);

            for (ParcelStatus target : ParcelStatus.values()) {
                assertThatThrownBy(() -> service.changeStatus(FIRST, target, GERLAND, null))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("Transition interdite pour le colis " + FIRST + " : "
                                + finalStatus + " \u2192 " + target);
                assertUnchanged(before);
            }
        }
    }

    // ------------------------------------------------------------------------------------ CA4

    @Nested
    @DisplayName("26-CA4 : saut d'étape et statut identique refusés, sans événement")
    class Ca4SkipAndSameStatus {

        @Test
        void ca4_createdVersInTransit_sautDEtapeRefuse() throws IOException {
            createValid();
            Snapshot before = snapshot(FIRST);

            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Transition interdite pour le colis MT-20261218-000001 : "
                            + "CREATED \u2192 IN_TRANSIT");

            assertUnchanged(before);
        }

        @Test
        void ca4_createdVersCreated_statutIdentiqueRefuse() throws IOException {
            createValid();
            Snapshot before = snapshot(FIRST);

            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.CREATED, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Transition interdite pour le colis MT-20261218-000001 : "
                            + "CREATED \u2192 CREATED");

            assertUnchanged(before);
        }

        @Test
        void ca4_apresLesRefus_aucunIdentifiantDEvenementConsomme() {
            createValid();
            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, GERLAND, null));
            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.CREATED, GERLAND, null));

            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);

            assertThat(service.getHistory(FIRST).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L, 2L);
        }
    }

    // ------------------------------------------------------------------------------------ CA5

    @Nested
    @DisplayName("26-CA5 : colis introuvable, aucune donnée modifiée")
    class Ca5UnknownParcel {

        @Test
        void ca5_numeroInexistant_messageExact() {
            assertThatThrownBy(() ->
                    service.changeStatus(UNKNOWN, ParcelStatus.PICKED_UP, GERLAND, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Colis introuvable : MT-20261218-999999");

            assertThat(storageFile(tempDir)).doesNotExist();
        }

        @Test
        void ca5_numeroInexistant_avecUnColisExistant_aucuneDonneeModifiee() throws IOException {
            createValid();
            Snapshot before = snapshot(FIRST);

            assertThatThrownBy(() ->
                    service.changeStatus(UNKNOWN, ParcelStatus.PICKED_UP, GERLAND, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Colis introuvable : MT-20261218-999999");

            assertUnchanged(before);
            // Le refus ne crée pas le colis et ne consomme aucun identifiant d'événement.
            assertThatThrownBy(() -> service.getHistory(UNKNOWN))
                    .hasMessage("Colis introuvable : MT-20261218-999999");
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);
            assertThat(service.getHistory(FIRST).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L, 2L);
        }
    }

    // ------------------------------------------------------------------------- matrice 7×7

    @Nested
    @DisplayName("Matrice complète 7×7 des transitions")
    class TransitionMatrix {

        static Stream<Arguments> allPairs() {
            return Arrays.stream(ParcelStatus.values()).flatMap(from ->
                    Arrays.stream(ParcelStatus.values()).map(to -> Arguments.of(from, to)));
        }

        /** La table de la spec §4 compte 7 transitions autorisées : les 42 autres sont refusées. */
        @Test
        void matrice_compte49Couples_dont7AutorisesSelonLaSpec() {
            assertThat(allPairs()).hasSize(49);
            assertThat(allPairs().filter(args -> ParcelLifecycle.isAllowed(
                    (ParcelStatus) args.get()[0], (ParcelStatus) args.get()[1]))).hasSize(7);
        }

        @ParameterizedTest(name = "{0} → {1}")
        @MethodSource("allPairs")
        void matrice_transition(ParcelStatus from, ParcelStatus to) throws IOException {
            createValid();
            bringTo(service, FIRST, from);
            assertThat(service.getHistory(FIRST).parcel().status()).isEqualTo(from);
            clock.advance(Duration.ofMinutes(5));
            Snapshot before = snapshot(FIRST);

            if (ParcelLifecycle.isAllowed(from, to)) {
                Parcel updated = service.changeStatus(FIRST, to, GERLAND, "Étape fictive");

                assertThat(updated.status()).isEqualTo(to);
                ParcelHistory after = service.getHistory(FIRST);
                assertThat(after.parcel().status()).isEqualTo(to);
                assertThat(after.events()).hasSize(before.history().events().size() + 1);
                assertThat(after.events()).startsWith(
                        before.history().events().toArray(TrackingEvent[]::new));
                TrackingEvent last = after.events().get(after.events().size() - 1);
                assertThat(last.status()).isEqualTo(to);
                assertThat(last.location()).isEqualTo(GERLAND);
                assertThat(last.timestamp()).isEqualTo(clock.instant());
                assertThat(readStorage(tempDir).parcels()).containsExactly(updated);
            } else {
                assertThatThrownBy(() -> service.changeStatus(FIRST, to, GERLAND, null))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("Transition interdite pour le colis " + FIRST + " : "
                                + from + " \u2192 " + to);

                assertUnchanged(before);
            }
        }
    }

    // ------------------------------------------------------- entrées et ordre des contrôles

    @Nested
    @DisplayName("Validation des entrées et ordre des contrôles")
    class InputValidation {

        @ParameterizedTest(name = "lieu [{0}] refusé")
        @NullAndEmptySource
        @ValueSource(strings = {"   ", " \t "})
        void lieuNullVideOuBlanc_refuse(String location) throws IOException {
            createValid();
            Snapshot before = snapshot(FIRST);

            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.PICKED_UP, location, "Commentaire"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Le lieu est obligatoire");

            assertUnchanged(before);
        }

        @Test
        void statutNull_refuse() throws IOException {
            createValid();
            Snapshot before = snapshot(FIRST);

            assertThatThrownBy(() -> service.changeStatus(FIRST, null, GERLAND, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Le nouveau statut est obligatoire");

            assertUnchanged(before);
        }

        @ParameterizedTest(name = "numéro [{0}] mal formé")
        @NullAndEmptySource
        @ValueSource(strings = {"MT-2026-1218-01", "mt-20261218-000001", " MT-20261218-000001",
                "MT-20261218-000001 ", "MT-20261218-0000001", "XX-20261218-000001"})
        void numeroMalForme_refuseAvantLaRechercheEtAvantLesAutresEntrees(String number)
                throws IOException {
            createValid();
            Snapshot before = snapshot(FIRST);

            // Statut et lieu aussi invalides : le format du numéro est contrôlé en premier.
            assertThatThrownBy(() -> service.changeStatus(number, null, null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("mal formé")
                    .hasMessageContaining("MT-AAAAMMJJ-NNNNNN");
            // Entrées valides par ailleurs : jamais « Colis introuvable ».
            assertThatThrownBy(() ->
                    service.changeStatus(number, ParcelStatus.PICKED_UP, GERLAND, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("mal formé")
                    .hasMessageNotContaining("introuvable");

            assertUnchanged(before);
        }

        @Test
        void ordre_statutAvantLieu() {
            createValid();

            assertThatThrownBy(() -> service.changeStatus(FIRST, null, " ", null))
                    .hasMessage("Le nouveau statut est obligatoire");
        }

        @Test
        void ordre_entreesAvantRechercheDuColis() {
            assertThatThrownBy(() -> service.changeStatus(UNKNOWN, null, GERLAND, null))
                    .hasMessage("Le nouveau statut est obligatoire");
            assertThatThrownBy(() ->
                    service.changeStatus(UNKNOWN, ParcelStatus.PICKED_UP, " ", null))
                    .hasMessage("Le lieu est obligatoire");
        }

        @Test
        void ordre_entreesAvantTableDesTransitions() throws IOException {
            createValid();
            bringTo(service, FIRST, ParcelStatus.DELIVERED);
            Snapshot before = snapshot(FIRST);

            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, "", null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Le lieu est obligatoire");

            assertUnchanged(before);
        }

        @Test
        void ordre_colisExistantAvantTableDesTransitions() {
            // CREATED → CREATED serait interdit, mais le colis n'existe pas.
            assertThatThrownBy(() ->
                    service.changeStatus(UNKNOWN, ParcelStatus.CREATED, GERLAND, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Colis introuvable : " + UNKNOWN);
        }

        @Test
        void changementDeStatut_neModifiePasLesAutresColis() {
            createValid();
            Parcel other = createValid();
            ParcelHistory otherBefore = service.getHistory(other.trackingNumber());

            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);

            assertThat(service.getHistory(other.trackingNumber())).isEqualTo(otherBefore);
        }
    }

    // ------------------------------------------------------------------------------ helpers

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
