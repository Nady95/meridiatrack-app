package com.example.meridiatrack.service;

import static com.example.meridiatrack.support.TestParcelServices.newService;
import static com.example.meridiatrack.support.TestParcelServices.readStorage;
import static com.example.meridiatrack.support.TestParcelServices.storageFile;
import static com.example.meridiatrack.support.TestParcelServices.writeStorage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.meridiatrack.model.Parcel;
import com.example.meridiatrack.model.ParcelData;
import com.example.meridiatrack.model.ParcelStatus;
import com.example.meridiatrack.model.TrackingEvent;
import com.example.meridiatrack.support.MutableClock;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Story 25 : créer un colis avec un numéro de suivi (F-01, RG-01, RG-05, RG-06).
 *
 * <p>Couvre 25-CA1 à 25-CA5. Le service est construit directement sur un fichier d'un
 * {@code @TempDir}, avec une {@link MutableClock} au fuseau Europe/Paris. Seule l'opération
 * {@code createParcel} est utilisée ; l'état persisté est vérifié en relisant le fichier JSON.
 */
class ParcelServiceCreateTest {

    // Données fictives reprises des critères d'acceptation.
    private static final String SENDER = "Atelier Brindille";
    private static final String RECIPIENT = "Camille Roux";
    private static final String ADDRESS = "12 rue des Lilas, 69003 Lyon";
    private static final double WEIGHT = 2.5;
    private static final String PROMISED = "2026-12-21";

    private static final LocalDate DAY_17 = LocalDate.of(2026, 12, 17);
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
        return createWithWeight(WEIGHT);
    }

    private Parcel createWithWeight(Double weight) {
        return service.createParcel(SENDER, RECIPIENT, ADDRESS, weight, PROMISED);
    }

    // ------------------------------------------------------------------------------------ CA1

    @Nested
    @DisplayName("25-CA1 : premier colis du jour, statut CREATED et événement CREATED")
    class Ca1FirstParcelOfTheDay {

        @Test
        void ca1_premierColisDuJour_numeroMT20261218_000001_statutCreated() {
            Parcel parcel = createValid();

            assertThat(parcel.trackingNumber()).isEqualTo("MT-20261218-000001");
            assertThat(parcel.status()).isEqualTo(ParcelStatus.CREATED);
            assertThat(parcel.sender()).isEqualTo(SENDER);
            assertThat(parcel.recipient()).isEqualTo(RECIPIENT);
            assertThat(parcel.deliveryAddress()).isEqualTo(ADDRESS);
            assertThat(parcel.weight()).isEqualTo(WEIGHT);
            assertThat(parcel.promisedDate()).isEqualTo(LocalDate.of(2026, 12, 21));
        }

        @Test
        void ca1_unEvenementCreatedHorodateParLHorloge_estPersiste() {
            Instant now = clock.instant();

            Parcel parcel = createValid();

            ParcelData stored = readStorage(tempDir);
            assertThat(stored.parcels()).containsExactly(parcel);
            assertThat(stored.events()).hasSize(1);
            TrackingEvent event = stored.events().get(0);
            assertThat(event.id()).isEqualTo(1L);
            assertThat(event.parcelTrackingNumber()).isEqualTo("MT-20261218-000001");
            assertThat(event.status()).isEqualTo(ParcelStatus.CREATED);
            assertThat(event.timestamp()).isEqualTo(now);
            assertThat(event.location()).isNull();
            assertThat(event.comment()).isNull();
        }

        @Test
        void ca1_fichierJson_datesAuFormatIso8601() throws IOException {
            createValid();

            String json = Files.readString(storageFile(tempDir));
            // 2026-12-18 10:00 à Paris = 09:00 UTC
            assertThat(json).contains("\"2026-12-21\"").contains("\"2026-12-18T09:00:00Z\"");
            assertThat(tempDir.resolve("parcels.json.tmp")).doesNotExist();
        }

        @Test
        void ca1_colisEtEvenement_restauresApresRechargement() {
            Parcel parcel = createValid();

            ParcelService reloaded = newService(tempDir, clock);
            Parcel next = reloaded.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, PROMISED);

            assertThat(next.trackingNumber()).isEqualTo("MT-20261218-000002");
            ParcelData stored = readStorage(tempDir);
            assertThat(stored.parcels()).extracting(Parcel::trackingNumber)
                    .containsExactly(parcel.trackingNumber(), next.trackingNumber());
            assertThat(stored.events()).extracting(TrackingEvent::id).containsExactly(1L, 2L);
        }

        @Test
        void ca1_chainesNettoyees() {
            Parcel parcel = service.createParcel(
                    "  " + SENDER + " ", "\t" + RECIPIENT + "  ", " " + ADDRESS + " ", WEIGHT,
                    " " + PROMISED + " ");

            assertThat(parcel.sender()).isEqualTo(SENDER);
            assertThat(parcel.recipient()).isEqualTo(RECIPIENT);
            assertThat(parcel.deliveryAddress()).isEqualTo(ADDRESS);
            assertThat(parcel.promisedDate()).isEqualTo(LocalDate.of(2026, 12, 21));
        }

        @Test
        void ca1_dateDuNumero_estLaDateDeParis_pasCelleUtc() {
            // 2026-12-18 00:30 à Paris = 2026-12-17 23:30 UTC
            clock.setInstant(DAY_18.atTime(LocalTime.of(0, 30)).atZone(MutableClock.PARIS)
                    .toInstant());

            assertThat(createValid().trackingNumber()).isEqualTo("MT-20261218-000001");
        }
    }

    // ------------------------------------------------------------------------------------ CA2

    @Nested
    @DisplayName("25-CA2 : numérotation par jour, à partir des colis existants")
    class Ca2DailyNumbering {

        @Test
        void ca2_avecHorlogeReglable_000003LeJourMemePuis000001LeLendemain() {
            clock = MutableClock.at(DAY_17);
            service = newService(tempDir, clock);
            for (int i = 0; i < 5; i++) {
                createValid();
            }
            assertThat(readStorage(tempDir).parcels()).extracting(Parcel::trackingNumber)
                    .contains("MT-20261217-000005");

            clock.plusDays(1);
            assertThat(createValid().trackingNumber()).isEqualTo("MT-20261218-000001");
            assertThat(createValid().trackingNumber()).isEqualTo("MT-20261218-000002");

            assertThat(createValid().trackingNumber()).isEqualTo("MT-20261218-000003");

            clock.plusDays(1);
            assertThat(createValid().trackingNumber()).isEqualTo("MT-20261219-000001");
        }

        @Test
        void ca2_aPartirDUnFichierPrecharge_000003LeJourMemePuis000001LeLendemain() {
            writeStorage(tempDir, """
                    {
                      "parcels": [
                        %s,
                        %s,
                        %s
                      ],
                      "events": [
                        %s,
                        %s,
                        %s
                      ]
                    }
                    """.formatted(
                    parcelJson("MT-20261217-000005"),
                    parcelJson("MT-20261218-000001"),
                    parcelJson("MT-20261218-000002"),
                    createdEventJson(1, "MT-20261217-000005", "2026-12-17T09:00:00Z"),
                    createdEventJson(2, "MT-20261218-000001", "2026-12-18T08:00:00Z"),
                    createdEventJson(3, "MT-20261218-000002", "2026-12-18T08:30:00Z")));
            service = newService(tempDir, clock);

            Parcel third = createValid();
            assertThat(third.trackingNumber()).isEqualTo("MT-20261218-000003");

            clock.plusDays(1);
            Parcel nextDay = createValid();
            assertThat(nextDay.trackingNumber()).isEqualTo("MT-20261219-000001");

            ParcelData stored = readStorage(tempDir);
            assertThat(stored.parcels()).hasSize(5);
            // Les identifiants d'événement continuent après le plus grand identifiant chargé.
            assertThat(stored.events()).extracting(TrackingEvent::id)
                    .containsExactly(1L, 2L, 3L, 4L, 5L);
        }

        @Test
        void ca2_numeroCalculeSurLePlusGrandDuJour_pasSurLeNombreDeColis() {
            // Trou dans la séquence : seul MT-20261218-000007 existe pour le jour.
            writeStorage(tempDir, """
                    { "parcels": [ %s ], "events": [ %s ] }
                    """.formatted(
                    parcelJson("MT-20261218-000007"),
                    createdEventJson(1, "MT-20261218-000007", "2026-12-18T08:00:00Z")));
            service = newService(tempDir, clock);

            assertThat(createValid().trackingNumber()).isEqualTo("MT-20261218-000008");
        }

        private String parcelJson(String trackingNumber) {
            return """
                    {"trackingNumber": "%s", "sender": "%s", "recipient": "%s",
                     "deliveryAddress": "%s", "weight": 2.5, "status": "CREATED",
                     "promisedDate": "2026-12-21"}"""
                    .formatted(trackingNumber, SENDER, RECIPIENT, ADDRESS);
        }

        private String createdEventJson(long id, String trackingNumber, String timestamp) {
            return """
                    {"id": %d, "parcelTrackingNumber": "%s", "status": "CREATED",
                     "timestamp": "%s", "location": null, "comment": null}"""
                    .formatted(id, trackingNumber, timestamp);
        }
    }

    // ------------------------------------------------------------------------------------ CA3

    @Nested
    @DisplayName("25-CA3 : bornes de poids incluses (0,1 et 30 kg)")
    class Ca3WeightBoundsIncluded {

        @Test
        void ca3_poidsMinimal0_1kg_accepte() {
            Parcel parcel = createWithWeight(0.1);

            assertThat(parcel.weight()).isEqualTo(0.1);
            assertThat(parcel.status()).isEqualTo(ParcelStatus.CREATED);
        }

        @Test
        void ca3_poidsMaximal30kg_accepte() {
            Parcel parcel = createWithWeight(30.0);

            assertThat(parcel.weight()).isEqualTo(30.0);
            assertThat(parcel.status()).isEqualTo(ParcelStatus.CREATED);
        }

        @Test
        void ca3_lesDeuxCreationsAuxBornes_sontPersistees() {
            Parcel light = createWithWeight(0.1);
            Parcel heavy = createWithWeight(30.0);

            assertThat(light.trackingNumber()).isEqualTo("MT-20261218-000001");
            assertThat(heavy.trackingNumber()).isEqualTo("MT-20261218-000002");
            ParcelData stored = readStorage(tempDir);
            assertThat(stored.parcels()).extracting(Parcel::weight).containsExactly(0.1, 30.0);
            assertThat(stored.events()).hasSize(2);
        }
    }

    // ------------------------------------------------------------------------------------ CA4

    @Nested
    @DisplayName("25-CA4 : poids hors limites refusé (RG-06), numéro non consommé")
    class Ca4WeightOutOfBounds {

        @ParameterizedTest(name = "poids {0} kg refusé")
        @ValueSource(strings = {"0.05", "30.5"})
        void ca4_poidsHorsLimites_refuseAvecRG06EtLaValeur(String weight) {
            assertThatThrownBy(() -> createWithWeight(Double.valueOf(weight)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("RG-06")
                    .hasMessageContaining(weight + " kg");

            assertNothingStored();
        }

        @Test
        void ca4_messageExempleDuCritere() {
            assertThatThrownBy(() -> createWithWeight(30.5))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("RG-06 : le poids 30.5 kg est hors limites (0,1 à 30 kg)");
        }

        @ParameterizedTest(name = "poids {0} refusé")
        @ValueSource(doubles = {0.0, -1.0, 0.09999, 30.00001, Double.NaN,
                Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
        void ca4_autresPoidsInvalides_refusesAvecRG06(double weight) {
            assertThatThrownBy(() -> createWithWeight(weight))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("RG-06");

            assertNothingStored();
        }

        @Test
        void ca4_poidsAbsent_refuse() {
            assertThatThrownBy(() -> createWithWeight(null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Le poids est obligatoire");

            assertNothingStored();
        }

        @Test
        void ca4_apresRefus_laCreationValideSuivanteRecoitLeNumeroQuiAuraitEteAttribue() {
            Parcel first = createValid();
            assertThat(first.trackingNumber()).isEqualTo("MT-20261218-000001");
            ParcelData before = readStorage(tempDir);

            assertThatThrownBy(() -> createWithWeight(0.05))
                    .hasMessageContaining("RG-06").hasMessageContaining("0.05");
            assertThatThrownBy(() -> createWithWeight(30.5))
                    .hasMessageContaining("RG-06").hasMessageContaining("30.5");
            assertThat(readStorage(tempDir)).isEqualTo(before);

            Parcel next = createValid();
            assertThat(next.trackingNumber()).isEqualTo("MT-20261218-000002");
            // Aucun identifiant d'événement consommé par les refus.
            assertThat(readStorage(tempDir).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L, 2L);
        }
    }

    // ------------------------------------------------------------------------------------ CA5

    @Nested
    @DisplayName("25-CA5 : champ obligatoire manquant, rien d'enregistré")
    class Ca5MissingMandatoryField {

        @ParameterizedTest(name = "destinataire [{0}] refusé")
        @NullAndEmptySource
        @ValueSource(strings = {"   ", " \t "})
        void ca5_destinataireBlancOuAbsent_refuse(String recipient) {
            assertThatThrownBy(() ->
                    service.createParcel(SENDER, recipient, ADDRESS, WEIGHT, PROMISED))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Le destinataire est obligatoire");

            assertNothingStored();
        }

        @ParameterizedTest(name = "date de promesse [{0}] refusée")
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void ca5_dateDePromesseAbsente_refusee(String promisedDate) {
            assertThatThrownBy(() ->
                    service.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, promisedDate))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("date de promesse")
                    .hasMessageContaining("obligatoire");

            assertNothingStored();
        }

        @ParameterizedTest(name = "date de promesse [{0}] non ISO refusée")
        @ValueSource(strings = {"21/12/2026", "2026-13-01", "2026-02-30", "demain"})
        void ca5_dateDePromesseInvalide_refusee(String promisedDate) {
            assertThatThrownBy(() ->
                    service.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, promisedDate))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("date de promesse")
                    .hasMessageContaining(promisedDate)
                    .hasMessageContaining("AAAA-MM-JJ");

            assertNothingStored();
        }

        @Test
        void ca5_expediteurBlanc_refuse() {
            assertThatThrownBy(() ->
                    service.createParcel("  ", RECIPIENT, ADDRESS, WEIGHT, PROMISED))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("L'expéditeur est obligatoire");

            assertNothingStored();
        }

        @Test
        void ca5_adresseBlanche_refusee() {
            assertThatThrownBy(() ->
                    service.createParcel(SENDER, RECIPIENT, " ", WEIGHT, PROMISED))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("L'adresse de livraison est obligatoire");

            assertNothingStored();
        }

        @Test
        void ca5_ordreDesControles_expediteurPuisDestinatairePuisAdressePuisPoidsPuisDate() {
            assertThatThrownBy(() -> service.createParcel(" ", " ", " ", 99.0, null))
                    .hasMessage("L'expéditeur est obligatoire");
            assertThatThrownBy(() -> service.createParcel(SENDER, " ", " ", 99.0, null))
                    .hasMessage("Le destinataire est obligatoire");
            assertThatThrownBy(() -> service.createParcel(SENDER, RECIPIENT, " ", 99.0, null))
                    .hasMessage("L'adresse de livraison est obligatoire");
            assertThatThrownBy(() -> service.createParcel(SENDER, RECIPIENT, ADDRESS, null, null))
                    .hasMessage("Le poids est obligatoire");
            assertThatThrownBy(() -> service.createParcel(SENDER, RECIPIENT, ADDRESS, 99.0, null))
                    .hasMessageContaining("RG-06");

            assertNothingStored();
        }

        @Test
        void ca5_refusApresUnColisExistant_fichierInchangeEtAucunEvenementAjoute()
                throws IOException {
            createValid();
            String before = Files.readString(storageFile(tempDir));

            assertThatThrownBy(() ->
                    service.createParcel(SENDER, "   ", ADDRESS, WEIGHT, PROMISED))
                    .hasMessage("Le destinataire est obligatoire");
            assertThatThrownBy(() ->
                    service.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, null))
                    .hasMessageContaining("date de promesse");

            assertThat(Files.readString(storageFile(tempDir))).isEqualTo(before);
            Parcel next = createValid();
            assertThat(next.trackingNumber()).isEqualTo("MT-20261218-000002");
            assertThat(readStorage(tempDir).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L, 2L);
        }
    }

    // ------------------------------------------------------------------------------ helpers

    /**
     * Vérifie qu'aucun colis ni événement n'a été enregistré : ni dans le fichier (absent ou
     * vide), ni en mémoire (la création valide suivante reçoit le numéro 000001 et l'événement 1).
     */
    private void assertNothingStored() {
        ParcelData stored = readStorage(tempDir);
        assertThat(stored.parcels()).isEmpty();
        assertThat(stored.events()).isEmpty();
        assertThat(tempDir.resolve("parcels.json.tmp")).doesNotExist();

        // Un rechargement du fichier ne voit rien non plus.
        ParcelService reloaded = newService(tempDir, clock);
        assertThat(reloaded).isNotNull();

        Parcel next = createValid();
        assertThat(next.trackingNumber()).isEqualTo("MT-20261218-000001");
        ParcelData after = readStorage(tempDir);
        assertThat(after.parcels()).containsExactly(next);
        assertThat(after.events()).extracting(TrackingEvent::id).containsExactly(1L);
    }
}
