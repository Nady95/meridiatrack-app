package com.example.meridiatrack.service;

import static com.example.meridiatrack.support.ParcelLifecycle.bringTo;
import static com.example.meridiatrack.support.TestParcelServices.newService;
import static com.example.meridiatrack.support.TestParcelServices.objectMapper;
import static com.example.meridiatrack.support.TestParcelServices.readStorage;
import static com.example.meridiatrack.support.TestParcelServices.storageFile;
import static com.example.meridiatrack.support.TestParcelServices.writeStorage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.meridiatrack.model.Parcel;
import com.example.meridiatrack.model.ParcelData;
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
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * T-14 : persistance du fichier JSON des colis.
 *
 * <p>(1) Le rechargement restaure colis, événements, numérotation et prochain identifiant
 * d'événement. (2) L'écriture est atomique : JSON valide, aucun {@code .tmp} restant.
 * (3) Échec d'écriture simulé par un <b>répertoire</b> {@code parcels.json.tmp} : pour
 * {@code createParcel} et {@code changeStatus}, une exception est levée, la mémoire est inchangée
 * (statut et événements) et ni le numéro de colis ni l'identifiant d'événement ne sont consommés.
 *
 * <p>T-19 : au chargement, un numéro de suivi mal formé ({@code null} compris) ou en double, ou un
 * JSON corrompu, fait échouer la construction avec une {@link IllegalStateException} ; le fichier
 * n'est jamais modifié.
 */
class ParcelServicePersistenceTest {

    // Données fictives reprises des critères d'acceptation.
    private static final String SENDER = "Atelier Brindille";
    private static final String RECIPIENT = "Camille Roux";
    private static final String ADDRESS = "12 rue des Lilas, 69003 Lyon";
    private static final double WEIGHT = 2.5;
    private static final String PROMISED = "2026-12-21";

    private static final String FIRST = "MT-20261218-000001";
    private static final String SECOND = "MT-20261218-000002";
    private static final String GERLAND = "Agence Lyon Gerland";

    @TempDir
    Path tempDir;

    MutableClock clock;
    ParcelService service;

    @BeforeEach
    void setUp() {
        clock = MutableClock.at(LocalDate.of(2026, 12, 18));
        service = newService(tempDir, clock);
    }

    private Parcel createValid() {
        return service.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, PROMISED);
    }

    private Path tmpFile() {
        return tempDir.resolve("parcels.json.tmp");
    }

    /** Chemin absolu du fichier, tel qu'il apparaît dans les messages d'erreur de load(). */
    private String absoluteStoragePath() {
        return storageFile(tempDir).toAbsolutePath().toString();
    }

    // ----------------------------------------------------------------------- (1) rechargement

    @Nested
    @DisplayName("(1) Rechargement : colis, événements, numérotation, prochain identifiant")
    class Reload {

        @Test
        void demarrageSansFichier_serviceVide_etAucunFichierCree() {
            assertThat(storageFile(tempDir)).doesNotExist();
            assertThatThrownBy(() -> service.getHistory(FIRST))
                    .hasMessage("Colis introuvable : " + FIRST);
            assertThat(storageFile(tempDir)).doesNotExist();
        }

        @Test
        void rechargement_restaureColisEtEvenements() {
            createValid();
            clock.advance(Duration.ofHours(1));
            createValid();
            clock.advance(Duration.ofHours(1));
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, "Commentaire fictif");
            ParcelHistory first = service.getHistory(FIRST);
            ParcelHistory second = service.getHistory(SECOND);

            ParcelService reloaded = newService(tempDir, clock);

            assertThat(reloaded.getHistory(FIRST)).isEqualTo(first);
            assertThat(reloaded.getHistory(SECOND)).isEqualTo(second);
            assertThat(reloaded.getHistory(FIRST).parcel().status())
                    .isEqualTo(ParcelStatus.PICKED_UP);
        }

        @Test
        void rechargement_restaureLaNumerotationEtLeProchainIdentifiantDEvenement() {
            createValid();
            createValid();
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);

            ParcelService reloaded = newService(tempDir, clock);
            Parcel third = reloaded.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, PROMISED);
            reloaded.changeStatus(SECOND, ParcelStatus.PICKED_UP, GERLAND, null);

            assertThat(third.trackingNumber()).isEqualTo("MT-20261218-000003");
            assertThat(reloaded.getHistory(third.trackingNumber()).events())
                    .extracting(TrackingEvent::id).containsExactly(4L);
            assertThat(reloaded.getHistory(SECOND).events())
                    .extracting(TrackingEvent::id).containsExactly(2L, 5L);
        }

        @Test
        void rechargement_prochainIdentifiant_estLePlusGrandChargePlusUn_memeAvecDesTrous() {
            writeStorage(tempDir, """
                    {"parcels": [
                      {"trackingNumber": "%s", "sender": "%s", "recipient": "%s",
                       "deliveryAddress": "%s", "weight": 2.5, "status": "PICKED_UP",
                       "promisedDate": "2026-12-21"}],
                     "events": [
                      {"id": 41, "parcelTrackingNumber": "%1$s", "status": "PICKED_UP",
                       "timestamp": "2026-12-18T09:00:00Z", "location": "Agence fictive",
                       "comment": null},
                      {"id": 7, "parcelTrackingNumber": "%1$s", "status": "CREATED",
                       "timestamp": "2026-12-18T08:00:00Z", "location": null, "comment": null}]}
                    """.formatted(FIRST, SENDER, RECIPIENT, ADDRESS));
            service = newService(tempDir, clock);

            service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, GERLAND, null);
            Parcel next = createValid();

            assertThat(service.getHistory(FIRST).events()).extracting(TrackingEvent::id)
                    .containsExactly(7L, 41L, 42L);
            assertThat(next.trackingNumber()).isEqualTo(SECOND);
            assertThat(service.getHistory(SECOND).events()).extracting(TrackingEvent::id)
                    .containsExactly(43L);
        }

        @Test
        void rechargement_repartLeLendemainA000001() {
            createValid();
            createValid();
            clock.plusDays(1);

            Parcel nextDay = newService(tempDir, clock)
                    .createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, PROMISED);

            assertThat(nextDay.trackingNumber()).isEqualTo("MT-20261219-000001");
        }

        @Test
        void fichierCorrompu_demarrageRefuse_etFichierNonEcrase() throws IOException {
            writeStorage(tempDir, "{ \"parcels\": [ { pas du json");
            byte[] before = Files.readAllBytes(storageFile(tempDir));

            // Avec Jackson 3, l'erreur de parsing est une JacksonException non vérifiée ;
            // load() l'enveloppe dans une IllegalStateException qui nomme le fichier.
            assertThatThrownBy(() -> newService(tempDir, clock))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("Impossible de lire les colis")
                    .hasMessageContaining(absoluteStoragePath())
                    .hasCauseInstanceOf(JacksonException.class);
            assertThat(Files.readAllBytes(storageFile(tempDir))).isEqualTo(before);
            assertThat(tmpFile()).doesNotExist();
        }

        @Test
        void fichierDansUnSousRepertoireInexistant_estCree() {
            Path nested = tempDir.resolve("sous").resolve("dossier").resolve("parcels.json");
            ParcelService nestedService =
                    new ParcelService(objectMapper(), clock, nested.toString());

            nestedService.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, PROMISED);

            assertThat(nested).exists();
            assertThat(new ParcelService(objectMapper(), clock, nested.toString())
                    .getHistory(FIRST).events()).hasSize(1);
        }
    }

    // ------------------------------------------- (1 bis) T-19 : numéros contrôlés au chargement

    @Nested
    @DisplayName("T-19 : numéros de suivi mal formés ou en double refusés au chargement")
    class LoadedTrackingNumbers {

        /** Colis JSON dont {@code trackingNumberJson} est la valeur brute (ex. "\"MT-…\"", "null"). */
        private String parcelJson(String trackingNumberJson) {
            return """
                    {"trackingNumber": %s, "sender": "%s", "recipient": "%s",
                     "deliveryAddress": "%s", "weight": 2.5, "status": "CREATED",
                     "promisedDate": "2026-12-21"}""".formatted(
                    trackingNumberJson, SENDER, RECIPIENT, ADDRESS);
        }

        private String eventJson(long id, String trackingNumber) {
            return """
                    {"id": %d, "parcelTrackingNumber": "%s", "status": "CREATED",
                     "timestamp": "2026-12-18T09:00:00Z", "location": null, "comment": null}"""
                    .formatted(id, trackingNumber);
        }

        private String storageJson(String... parcels) {
            return "{\"parcels\": [" + String.join(",\n", parcels) + "], \"events\": []}";
        }

        private String quoted(String value) {
            return "\"" + value + "\"";
        }

        /** Vérifie le refus de démarrer avec le message exact et un fichier intact octet pour octet. */
        private void assertStartupRefused(String json, String expectedDetail) throws IOException {
            writeStorage(tempDir, json);
            byte[] before = Files.readAllBytes(storageFile(tempDir));

            assertThatThrownBy(() -> newService(tempDir, clock))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Impossible de lire les colis " + absoluteStoragePath()
                            + " : " + expectedDetail);

            assertThat(Files.readAllBytes(storageFile(tempDir))).isEqualTo(before);
            try (Stream<Path> files = Files.list(tempDir)) {
                assertThat(files.map(path -> path.getFileName().toString()))
                        .containsExactly("parcels.json");
            }
        }

        @Test
        void numeroAvecPrefixeDuJourMaisSuffixeAlphanumerique_estRefuse() throws IOException {
            assertStartupRefused(
                    storageJson(parcelJson(quoted(FIRST)), parcelJson(quoted("MT-20261218-12AB"))),
                    "numéro mal formé « MT-20261218-12AB »");
        }

        @ParameterizedTest(name = "« {0} »")
        @ValueSource(strings = {
                "mt-20261218-000001",   // minuscules
                "Mt-20261218-000001",   // casse mixte
                "MT-20261218-00001",    // suffixe trop court
                "MT-20261218-0000001",  // suffixe trop long
                "MT-2026121-000001",    // date trop courte
                "MT-202612180-000001",  // date trop longue
                "",                     // vide
                " MT-20261218-000001",  // espace en tête
                "MT-20261218-000001 ",  // espace en fin
                "XX-20261218-000001"    // mauvais préfixe
        })
        void numeroMalForme_estRefuse(String number) throws IOException {
            assertStartupRefused(storageJson(parcelJson(quoted(number))),
                    "numéro mal formé « " + number + " »");
        }

        @Test
        void numeroNullExplicite_estRefuse() throws IOException {
            assertStartupRefused(storageJson(parcelJson("null")), "numéro mal formé « null »");
        }

        @Test
        void numeroAbsent_estRefuseCommeNull() throws IOException {
            String parcelWithoutNumber = """
                    {"sender": "%s", "recipient": "%s", "deliveryAddress": "%s",
                     "weight": 2.5, "status": "CREATED", "promisedDate": "2026-12-21"}"""
                    .formatted(SENDER, RECIPIENT, ADDRESS);
            assertStartupRefused(storageJson(parcelWithoutNumber), "numéro mal formé « null »");
        }

        @Test
        void numeroEnDouble_estRefuse() throws IOException {
            assertStartupRefused(
                    storageJson(parcelJson(quoted(FIRST)), parcelJson(quoted(SECOND)),
                            parcelJson(quoted(FIRST))),
                    "numéro en double « " + FIRST + " »");
        }

        @Test
        void premierProblemeRencontre_estSignale() throws IOException {
            // Le double (FIRST) précède le numéro mal formé : c'est lui qui est signalé.
            assertStartupRefused(
                    storageJson(parcelJson(quoted(FIRST)), parcelJson(quoted(FIRST)),
                            parcelJson(quoted("MT-20261218-12AB"))),
                    "numéro en double « " + FIRST + " »");
        }

        @Test
        void fichierValide_seChargeNormalement_sansModification() throws IOException {
            writeStorage(tempDir, "{\"parcels\": [" + parcelJson(quoted(FIRST)) + ",\n"
                    + parcelJson(quoted(SECOND)) + "], \"events\": ["
                    + eventJson(1, FIRST) + ",\n" + eventJson(2, SECOND) + "]}");
            byte[] before = Files.readAllBytes(storageFile(tempDir));

            ParcelService loaded = newService(tempDir, clock);

            assertThat(loaded.getHistory(FIRST).parcel().status()).isEqualTo(ParcelStatus.CREATED);
            assertThat(loaded.getHistory(FIRST).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L);
            assertThat(loaded.getHistory(SECOND).events()).extracting(TrackingEvent::id)
                    .containsExactly(2L);
            assertThat(Files.readAllBytes(storageFile(tempDir))).isEqualTo(before);
            assertThat(tmpFile()).doesNotExist();

            // La numérotation et les identifiants reprennent après les données chargées.
            Parcel next = loaded.createParcel(SENDER, RECIPIENT, ADDRESS, WEIGHT, PROMISED);
            assertThat(next.trackingNumber()).isEqualTo("MT-20261218-000003");
            assertThat(loaded.getHistory(next.trackingNumber()).events())
                    .extracting(TrackingEvent::id).containsExactly(3L);
        }
    }

    // ------------------------------------------------------------------ (2) écriture atomique

    @Nested
    @DisplayName("(2) Écriture atomique : JSON valide, aucun .tmp")
    class AtomicWrite {

        @Test
        void apresChaqueEcriture_jsonValideEtAucunTmp() throws IOException {
            createValid();
            assertValidJsonAndNoTmp(1, 1);

            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);
            assertValidJsonAndNoTmp(1, 2);

            createValid();
            assertValidJsonAndNoTmp(2, 3);
        }

        @Test
        void fichier_datesIso8601_etEvenementsTriesParIdentifiant() throws IOException {
            createValid();
            clock.advance(Duration.ofMinutes(90));
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);

            String json = Files.readString(storageFile(tempDir));
            JsonNode root = objectMapper().readTree(json);
            assertThat(root.get("parcels").get(0).get("promisedDate").asString())
                    .isEqualTo("2026-12-21");
            // 10:00 puis 11:30 à Paris = 09:00 et 10:30 UTC.
            assertThat(root.get("events").get(0).get("timestamp").asString())
                    .isEqualTo("2026-12-18T09:00:00Z");
            assertThat(root.get("events").get(1).get("timestamp").asString())
                    .isEqualTo("2026-12-18T10:30:00Z");
            assertThat(readStorage(tempDir).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L, 2L);
        }

        private void assertValidJsonAndNoTmp(int parcels, int events) throws IOException {
            String json = Files.readString(storageFile(tempDir));
            JsonNode root = objectMapper().readTree(json);
            assertThat(root.isObject()).isTrue();
            assertThat(root.get("parcels").isArray()).isTrue();
            assertThat(root.get("events").isArray()).isTrue();
            ParcelData data = readStorage(tempDir);
            assertThat(data.parcels()).hasSize(parcels);
            assertThat(data.events()).hasSize(events);
            assertThat(tmpFile()).doesNotExist();
            try (Stream<Path> files = Files.list(tempDir)) {
                assertThat(files.map(path -> path.getFileName().toString()))
                        .containsExactly("parcels.json");
            }
        }
    }

    // ------------------------------------------------------------- (3) échec d'écriture simulé

    @Nested
    @DisplayName("(3) Échec d'écriture simulé : exception, mémoire inchangée, rien consommé")
    class WriteFailure {

        @Test
        void createParcel_echecDEcriture_exceptionEtRienDeConsomme() throws IOException {
            createValid();
            ParcelHistory firstBefore = service.getHistory(FIRST);
            String fileBefore = Files.readString(storageFile(tempDir));
            Files.createDirectory(tmpFile());

            assertThatThrownBy(this::createValidInOuterService)
                    .isInstanceOf(UncheckedIOException.class)
                    .hasMessageContaining("parcels.json");

            // Mémoire : le colis 000002 n'existe pas, le colis 000001 est intact.
            assertThatThrownBy(() -> service.getHistory(SECOND))
                    .hasMessage("Colis introuvable : " + SECOND);
            assertThat(service.getHistory(FIRST)).isEqualTo(firstBefore);
            // Fichier : inchangé.
            assertThat(Files.readString(storageFile(tempDir))).isEqualTo(fileBefore);

            // Une fois l'obstacle levé, le numéro et l'identifiant d'événement sont réattribués.
            Files.delete(tmpFile());
            Parcel retried = createValid();
            assertThat(retried.trackingNumber()).isEqualTo(SECOND);
            assertThat(service.getHistory(SECOND).events()).extracting(TrackingEvent::id)
                    .containsExactly(2L);
            assertThat(tmpFile()).doesNotExist();
        }

        @Test
        void createParcel_premierColis_echecDEcriture_aucunFichierEtNumeroNonConsomme()
                throws IOException {
            Files.createDirectory(tmpFile());

            assertThatThrownBy(this::createValidInOuterService)
                    .isInstanceOf(UncheckedIOException.class);

            assertThatThrownBy(() -> service.getHistory(FIRST))
                    .hasMessage("Colis introuvable : " + FIRST);
            assertThat(storageFile(tempDir)).doesNotExist();

            Files.delete(tmpFile());
            assertThat(createValid().trackingNumber()).isEqualTo(FIRST);
            assertThat(service.getHistory(FIRST).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L);
        }

        @Test
        void changeStatus_echecDEcriture_statutEtEvenementsInchanges() throws IOException {
            createValid();
            clock.advance(Duration.ofHours(1));
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);
            ParcelHistory before = service.getHistory(FIRST);
            String fileBefore = Files.readString(storageFile(tempDir));
            Files.createDirectory(tmpFile());
            clock.advance(Duration.ofHours(1));

            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, "Hub Saint-Priest", null))
                    .isInstanceOf(UncheckedIOException.class)
                    .hasMessageContaining("parcels.json");

            ParcelHistory after = service.getHistory(FIRST);
            assertThat(after.parcel().status()).isEqualTo(ParcelStatus.PICKED_UP);
            assertThat(after.events()).isEqualTo(before.events());
            assertThat(after).isEqualTo(before);
            assertThat(Files.readString(storageFile(tempDir))).isEqualTo(fileBefore);

            // La transition depuis PICKED_UP reste possible, avec l'identifiant 3 non consommé.
            Files.delete(tmpFile());
            Parcel updated = service.changeStatus(
                    FIRST, ParcelStatus.IN_TRANSIT, "Hub Saint-Priest", null);
            assertThat(updated.status()).isEqualTo(ParcelStatus.IN_TRANSIT);
            assertThat(service.getHistory(FIRST).events()).extracting(TrackingEvent::id)
                    .containsExactly(1L, 2L, 3L);
            assertThat(newService(tempDir, clock).getHistory(FIRST))
                    .isEqualTo(service.getHistory(FIRST));
        }

        @Test
        void changeStatus_echecDEcriture_nAffectePasLeNumeroDuColisSuivant() throws IOException {
            createValid();
            bringTo(service, FIRST, ParcelStatus.OUT_FOR_DELIVERY);
            ParcelHistory before = service.getHistory(FIRST);
            Files.createDirectory(tmpFile());

            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.DELIVERED, ADDRESS, null))
                    .isInstanceOf(UncheckedIOException.class);
            assertThatThrownBy(this::createValidInOuterService)
                    .isInstanceOf(UncheckedIOException.class);

            assertThat(service.getHistory(FIRST)).isEqualTo(before);
            Files.delete(tmpFile());
            Parcel next = createValid();
            assertThat(next.trackingNumber()).isEqualTo(SECOND);
            assertThat(service.getHistory(SECOND).events()).extracting(TrackingEvent::id)
                    .containsExactly(5L);
        }

        @Test
        void apresEchec_rechargementDuFichier_coherentAvecLaMemoire() throws IOException {
            createValid();
            service.changeStatus(FIRST, ParcelStatus.PICKED_UP, GERLAND, null);
            Files.createDirectory(tmpFile());
            assertThatThrownBy(() ->
                    service.changeStatus(FIRST, ParcelStatus.IN_TRANSIT, GERLAND, null))
                    .isInstanceOf(UncheckedIOException.class);
            assertThatThrownBy(this::createValidInOuterService)
                    .isInstanceOf(UncheckedIOException.class);
            Files.delete(tmpFile());

            assertThat(newService(tempDir, clock).getHistory(FIRST))
                    .isEqualTo(service.getHistory(FIRST));
            assertThatThrownBy(() -> newService(tempDir, clock).getHistory(SECOND))
                    .hasMessage("Colis introuvable : " + SECOND);
        }

        private void createValidInOuterService() {
            createValid();
        }
    }
}
