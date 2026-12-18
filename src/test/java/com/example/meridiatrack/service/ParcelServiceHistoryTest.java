package com.example.meridiatrack.service;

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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Story 27 : consulter l'historique de suivi d'un colis (F-02, RG-01, RG-05).
 *
 * <p>Couvre 27-CA1 à 27-CA5 côté service : contenu et ordre de l'historique (horodatage puis
 * identifiant, y compris avec une horloge figée), validation du numéro avant la recherche,
 * liste non modifiable, stabilité entre deux appels et après rechargement du fichier. La partie
 * « aucune opération exposée ne modifie un événement » est dans {@code ParcelToolsContractTest}.
 */
class ParcelServiceHistoryTest {

    // Données fictives reprises des critères d'acceptation.
    private static final String SENDER = "Atelier Brindille";
    private static final String RECIPIENT = "Camille Roux";
    private static final String ADDRESS = "12 rue des Lilas, 69003 Lyon";
    private static final double WEIGHT = 2.5;
    private static final String PROMISED = "2026-12-21";

    private static final String FIRST = "MT-20261218-000001";
    private static final String UNKNOWN = "MT-20261218-999999";
    private static final String GERLAND = "Agence Lyon Gerland";
    private static final String SAINT_PRIEST = "Hub Saint-Priest";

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

    /** Scénario de 27-CA1, avec 1 h entre chaque étape. Renvoie les 3 horodatages. */
    private List<Instant> createdPickedUpInTransit() {
        Instant t1 = clock.instant();
        createValid();
        clock.advance(Duration.ofHours(1));
        Instant t2 = clock.instant();
        service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, "Enlèvement chez l'expéditeur");
        clock.advance(Duration.ofHours(1));
        Instant t3 = clock.instant();
        service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, SAINT_PRIEST, null);
        return List.of(t1, t2, t3);
    }

    // ------------------------------------------------------------------------------------ CA1

    @Nested
    @DisplayName("27-CA1 : colis complet puis 3 événements du plus ancien au plus récent")
    class Ca1FullHistory {

        @Test
        void ca1_colisAvecTousSesChamps_statutActuelInTransit() {
            createdPickedUpInTransit();

            Parcel parcel = service.getHistory(FIRST).parcel();

            assertThat(parcel.trackingNumber()).isEqualTo(FIRST);
            assertThat(parcel.status()).isEqualTo(ParcelStatus.IN_TRANSIT);
            assertThat(parcel.sender()).isEqualTo(SENDER);
            assertThat(parcel.recipient()).isEqualTo(RECIPIENT);
            assertThat(parcel.deliveryAddress()).isEqualTo(ADDRESS);
            assertThat(parcel.weight()).isEqualTo(WEIGHT);
            assertThat(parcel.promisedDate()).isEqualTo(LocalDate.of(2026, 12, 21));
        }

        @Test
        void ca1_troisEvenementsOrdonnes_avecHorodatageLieuEtCommentaire() {
            List<Instant> times = createdPickedUpInTransit();

            List<TrackingEvent> events = service.getHistory(FIRST).events();

            assertThat(events).extracting(TrackingEvent::status).containsExactly(
                    ParcelStatus.CREATED, ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT);
            assertThat(events).extracting(TrackingEvent::timestamp).containsExactlyElementsOf(times);
            assertThat(events).extracting(TrackingEvent::location)
                    .containsExactly(null, GERLAND, SAINT_PRIEST);
            assertThat(events).extracting(TrackingEvent::comment)
                    .containsExactly(null, "Enlèvement chez l'expéditeur", null);
            assertThat(events).extracting(TrackingEvent::parcelTrackingNumber).containsOnly(FIRST);
            assertThat(events).extracting(TrackingEvent::id).containsExactly(1L, 2L, 3L);
        }

        @Test
        void ca1_horlogeFigee_lIdentifiantDepartageLOrdre() {
            // L'horloge ne bouge jamais : les 3 événements ont le même horodatage.
            createValid();
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);
            service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, SAINT_PRIEST, null);

            List<TrackingEvent> events = service.getHistory(FIRST).events();

            assertThat(events).extracting(TrackingEvent::timestamp).containsOnly(clock.instant());
            assertThat(events).extracting(TrackingEvent::id).containsExactly(1L, 2L, 3L);
            assertThat(events).extracting(TrackingEvent::status).containsExactly(
                    ParcelStatus.CREATED, ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT);
        }

        @Test
        void ca1_ordreParHorodatagePuisIdentifiant_independammentDeLOrdreDuFichier() {
            // Fichier fictif : événements stockés dans le désordre ; id 2 a l'horodatage le plus
            // récent ; ids 3 et 4 ont le même horodatage (l'id départage).
            writeStorage(tempDir, """
                    {"parcels": [
                      {"trackingNumber": "%s", "sender": "%s", "recipient": "%s",
                       "deliveryAddress": "%s", "weight": 2.5, "status": "OUT_FOR_DELIVERY",
                       "promisedDate": "2026-12-21"}],
                     "events": [
                      {"id": 4, "parcelTrackingNumber": "%1$s", "status": "IN_TRANSIT",
                       "timestamp": "2026-12-18T10:00:00Z", "location": "B", "comment": null},
                      {"id": 2, "parcelTrackingNumber": "%1$s", "status": "OUT_FOR_DELIVERY",
                       "timestamp": "2026-12-18T12:00:00Z", "location": "C", "comment": null},
                      {"id": 3, "parcelTrackingNumber": "%1$s", "status": "PICKED_UP",
                       "timestamp": "2026-12-18T10:00:00Z", "location": "A", "comment": null},
                      {"id": 1, "parcelTrackingNumber": "%1$s", "status": "CREATED",
                       "timestamp": "2026-12-18T08:00:00Z", "location": null, "comment": null}]}
                    """.formatted(FIRST, SENDER, RECIPIENT, ADDRESS));
            service = newService(tempDir, clock);

            List<TrackingEvent> events = service.getHistory(FIRST).events();

            assertThat(events).extracting(TrackingEvent::id).containsExactly(1L, 3L, 4L, 2L);
            assertThat(events).extracting(TrackingEvent::status).containsExactly(
                    ParcelStatus.CREATED, ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT,
                    ParcelStatus.OUT_FOR_DELIVERY);
        }

        @Test
        void ca1_historique_neContientQueLesEvenementsDuColis() {
            createValid();
            Parcel other = createValid();
            service.changeStatus(other.trackingNumber(), ParcelStatus.PICKED_UP, GERLAND, null);
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);

            assertThat(service.getHistory(FIRST).events())
                    .extracting(TrackingEvent::parcelTrackingNumber).containsOnly(FIRST);
            assertThat(service.getHistory(FIRST).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L, 4L);
            assertThat(service.getHistory(other.trackingNumber()).events())
                    .extracting(TrackingEvent::id).containsExactly(2L, 3L);
        }
    }

    // ------------------------------------------------------------------------------------ CA2

    @Nested
    @DisplayName("27-CA2 : colis neuf, exactement 1 événement CREATED")
    class Ca2NewParcel {

        @Test
        void ca2_colisNeuf_unSeulEvenementCreated() {
            Parcel parcel = createValid();

            ParcelHistory history = service.getHistory(parcel.trackingNumber());

            assertThat(history.parcel()).isEqualTo(parcel);
            assertThat(history.parcel().status()).isEqualTo(ParcelStatus.CREATED);
            assertThat(history.events()).hasSize(1);
            TrackingEvent event = history.events().get(0);
            assertThat(event.status()).isEqualTo(ParcelStatus.CREATED);
            assertThat(event.parcelTrackingNumber()).isEqualTo(parcel.trackingNumber());
            assertThat(event.timestamp()).isEqualTo(clock.instant());
            assertThat(event.location()).isNull();
            assertThat(event.comment()).isNull();
        }
    }

    // ------------------------------------------------------------------------------------ CA3

    @Nested
    @DisplayName("27-CA3 : numéro mal formé refusé, format rappelé")
    class Ca3MalformedNumber {

        @ParameterizedTest(name = "numéro [{0}] mal formé")
        @NullAndEmptySource
        @ValueSource(strings = {"MT-2026-1218-01", "mt-20261218-000001", "   ",
                " MT-20261218-000001", "MT-20261218-00001", "MT-2026121-000001"})
        void ca3_numeroMalForme_refuseAvecMalFormeEtLeFormat(String number) {
            assertThatThrownBy(() -> service.getHistory(number))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("mal formé")
                    .hasMessageContaining("MT-AAAAMMJJ-NNNNNN");
        }

        @Test
        void ca3_casseVerifieeAvantLaRecherche_memeSiLeColisExisteEnMajuscules() {
            createValid();

            assertThatThrownBy(() -> service.getHistory("mt-20261218-000001"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("mal formé")
                    .hasMessageNotContaining("introuvable");
        }
    }

    // ------------------------------------------------------------------------------------ CA4

    @Nested
    @DisplayName("27-CA4 : numéro bien formé mais inconnu")
    class Ca4UnknownParcel {

        @Test
        void ca4_numeroInconnu_messageExact() {
            createValid();

            assertThatThrownBy(() -> service.getHistory(UNKNOWN))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Colis introuvable : MT-20261218-999999");
        }

        @Test
        void ca4_serviceVide_messageExact_etAucunFichierCree() {
            assertThatThrownBy(() -> service.getHistory(UNKNOWN))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Colis introuvable : MT-20261218-999999");
            assertThat(storageFile(tempDir)).doesNotExist();
        }
    }

    // ------------------------------------------------------------------------------------ CA5

    @Nested
    @DisplayName("27-CA5 : événements immuables, mêmes résultats au deuxième appel")
    class Ca5ImmutableEvents {

        @Test
        void ca5_deuxAppelsSuccessifs_memesEvenementsMemesHorodatages() {
            createdPickedUpInTransit();

            ParcelHistory first = service.getHistory(FIRST);
            clock.advance(Duration.ofDays(1));
            ParcelHistory second = service.getHistory(FIRST);

            assertThat(second).isEqualTo(first);
            assertThat(second.events()).extracting(TrackingEvent::timestamp)
                    .containsExactlyElementsOf(
                            first.events().stream().map(TrackingEvent::timestamp).toList());
        }

        @Test
        void ca5_listeDEvenementsNonModifiable() {
            createdPickedUpInTransit();
            List<TrackingEvent> events = service.getHistory(FIRST).events();
            TrackingEvent extra = new TrackingEvent(
                    99, FIRST, ParcelStatus.DELIVERED, clock.instant(), "Faux lieu", null);

            assertThatThrownBy(() -> events.add(extra))
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> events.remove(0))
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> events.set(0, extra))
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(events::clear)
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> events.sort(null))
                    .isInstanceOf(UnsupportedOperationException.class);

            assertThat(service.getHistory(FIRST).events()).hasSize(3);
        }

        @Test
        void ca5_operationsSurDAutresColis_neModifientPasLHistorique() {
            createdPickedUpInTransit();
            ParcelHistory before = service.getHistory(FIRST);

            clock.advance(Duration.ofHours(3));
            Parcel other = createValid();
            service.changeStatus(other.trackingNumber(), ParcelStatus.PICKED_UP, GERLAND, null);

            assertThat(service.getHistory(FIRST)).isEqualTo(before);
        }

        @Test
        void ca5_nouveauChangementDeStatut_ajouteSansModifierLesEvenementsExistants() {
            createdPickedUpInTransit();
            List<TrackingEvent> before = service.getHistory(FIRST).events();

            clock.advance(Duration.ofHours(1));
            service.changeStatus(FIRST, ParcelStatus.OUT_FOR_DELIVERY, "Agence Lyon 3", null);

            List<TrackingEvent> after = service.getHistory(FIRST).events();
            assertThat(after).hasSize(4);
            assertThat(after.subList(0, 3)).isEqualTo(before);
        }

        @Test
        void ca5_refusDeChangement_neModifiePasLHistorique() {
            createdPickedUpInTransit();
            ParcelHistory before = service.getHistory(FIRST);

            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.DELIVERED, GERLAND, null))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(service.getHistory(FIRST)).isEqualTo(before);
        }

        @Test
        void ca5_historiqueIdentiqueApresRechargementDuFichier() throws IOException {
            createdPickedUpInTransit();
            ParcelHistory before = service.getHistory(FIRST);
            String fileBefore = Files.readString(storageFile(tempDir));

            ParcelService reloaded = newService(tempDir, clock);

            assertThat(reloaded.getHistory(FIRST)).isEqualTo(before);
            // La consultation n'écrit rien.
            assertThat(Files.readString(storageFile(tempDir))).isEqualTo(fileBefore);
        }

        @Test
        void ca5_horlogeFigee_historiqueIdentiqueApresRechargement() {
            createValid();
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);
            service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, SAINT_PRIEST, null);
            ParcelHistory before = service.getHistory(FIRST);

            ParcelHistory reloaded = newService(tempDir, clock).getHistory(FIRST);

            assertThat(reloaded).isEqualTo(before);
            assertThat(reloaded.events()).extracting(TrackingEvent::status).containsExactly(
                    ParcelStatus.CREATED, ParcelStatus.PICKED_UP, ParcelStatus.IN_TRANSIT);
        }

        @Test
        void ca5_consultation_nEcritPasLeFichier() throws IOException {
            createdPickedUpInTransit();
            String fileBefore = Files.readString(storageFile(tempDir));
            var storedBefore = readStorage(tempDir);

            service.getHistory(FIRST);
            assertThatThrownBy(() -> service.getHistory(UNKNOWN));
            assertThatThrownBy(() -> service.getHistory("mal-forme"));

            assertThat(Files.readString(storageFile(tempDir))).isEqualTo(fileBefore);
            assertThat(readStorage(tempDir)).isEqualTo(storedBefore);
        }
    }
}
