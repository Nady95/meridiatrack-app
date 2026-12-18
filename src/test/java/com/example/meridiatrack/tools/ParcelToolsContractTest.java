package com.example.meridiatrack.tools;

import static com.example.meridiatrack.support.TestParcelServices.newService;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.meridiatrack.model.Parcel;
import com.example.meridiatrack.model.ParcelHistory;
import com.example.meridiatrack.model.ParcelStatus;
import com.example.meridiatrack.model.TrackingEvent;
import com.example.meridiatrack.service.ParcelService;
import com.example.meridiatrack.support.MutableClock;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.mcp.annotation.McpTool;

/**
 * Story 27, critère 5 (RG-05) : contrat des outils MCP de suivi de colis.
 *
 * <p>Par réflexion : la liste exacte des méthodes {@code @McpTool} de {@link ParcelTools} est
 * {@code create_parcel}, {@code update_parcel_status} et {@code get_parcel_history}, et aucune
 * opération exposée (outils et méthodes publiques du service) ne vise la modification ou la
 * suppression d'un événement. Par comportement : l'appel de chaque outil laisse intacts les
 * événements déjà enregistrés.
 */
@DisplayName("27-CA5 : aucune opération exposée ne modifie ni ne supprime un événement")
class ParcelToolsContractTest {

    private static final String FIRST = "MT-20261218-000001";

    /** Mots qui trahiraient une opération de modification ou de suppression. */
    private static final List<String> FORBIDDEN_WORDS = List.of(
            "delete", "remove", "erase", "purge", "clear", "edit", "modify", "replace",
            "overwrite", "rewrite", "event", "supprim", "modifi");

    @TempDir
    Path tempDir;

    private static List<Method> mcpToolMethods() {
        return Arrays.stream(ParcelTools.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(McpTool.class))
                .toList();
    }

    @Test
    void ca5_listeExacteDesOutilsMcp() {
        assertThat(mcpToolMethods())
                .extracting(method -> method.getAnnotation(McpTool.class).name())
                .containsExactlyInAnyOrder(
                        "create_parcel", "update_parcel_status", "get_parcel_history");
    }

    @Test
    void ca5_chaqueOutilEstPublicEtDelegueAUneMethodeDuService() {
        Map<String, String> javaNameByTool = mcpToolMethods().stream().collect(Collectors.toMap(
                method -> method.getAnnotation(McpTool.class).name(), Method::getName));

        assertThat(javaNameByTool).containsExactlyInAnyOrderEntriesOf(Map.of(
                "create_parcel", "createParcel",
                "update_parcel_status", "updateParcelStatus",
                "get_parcel_history", "getParcelHistory"));
        assertThat(mcpToolMethods()).allSatisfy(method ->
                assertThat(Modifier.isPublic(method.getModifiers())).isTrue());
    }

    @Test
    void ca5_aucuneAutreMethodePubliqueDansParcelTools() {
        List<String> publicMethods = Arrays.stream(ParcelTools.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .filter(method -> !method.isSynthetic())
                .map(Method::getName)
                .toList();

        assertThat(publicMethods).containsExactlyInAnyOrder(
                "createParcel", "updateParcelStatus", "getParcelHistory");
    }

    @Test
    void ca5_aucunOutilNeVisaLaModificationOuLaSuppressionDUnEvenement() {
        assertThat(mcpToolMethods()).allSatisfy(method -> {
            String toolName = method.getAnnotation(McpTool.class).name().toLowerCase(Locale.ROOT);
            String javaName = method.getName().toLowerCase(Locale.ROOT);
            for (String word : FORBIDDEN_WORDS) {
                assertThat(toolName).as("nom d'outil %s", toolName).doesNotContain(word);
                assertThat(javaName).as("méthode %s", javaName).doesNotContain(word);
            }
            // Aucun outil ne reçoit un événement ni un identifiant d'événement.
            for (Parameter parameter : method.getParameters()) {
                assertThat(parameter.getType()).isNotEqualTo(TrackingEvent.class);
                assertThat(parameter.getName().toLowerCase(Locale.ROOT))
                        .doesNotContain("event");
            }
        });
    }

    @Test
    void ca5_lesMethodesPubliquesDuServiceSontLimiteesAuxTroisOperations() {
        List<String> publicMethods = Arrays.stream(ParcelService.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .filter(method -> !method.isSynthetic())
                .map(Method::getName)
                .toList();

        assertThat(publicMethods).containsExactlyInAnyOrder(
                "createParcel", "changeStatus", "getHistory");
    }

    @Test
    void ca5_appelerChaqueOutil_laisseIntactsLesEvenementsExistants() {
        MutableClock clock = MutableClock.at(LocalDate.of(2026, 12, 18));
        ParcelTools tools = new ParcelTools(newService(tempDir, clock));

        Parcel parcel = tools.createParcel(
                "Atelier Brindille", "Camille Roux", "12 rue des Lilas, 69003 Lyon", 2.5,
                "2026-12-21");
        assertThat(parcel.trackingNumber()).isEqualTo(FIRST);
        clock.advance(Duration.ofHours(1));
        tools.updateParcelStatus(FIRST, ParcelStatus.PICKED_UP, "Agence Lyon Gerland", null);
        ParcelHistory consulted = tools.getParcelHistory(FIRST);
        List<TrackingEvent> before = consulted.events();
        assertThat(before).hasSize(2);

        // Chaque outil est appelé à nouveau, y compris avec des appels refusés.
        clock.advance(Duration.ofHours(1));
        tools.createParcel("Atelier Brindille", "Camille Roux", "12 rue des Lilas, 69003 Lyon",
                2.5, "2026-12-21");
        clock.advance(Duration.ofHours(1));
        tools.updateParcelStatus(FIRST, ParcelStatus.IN_TRANSIT, "Hub Saint-Priest", null);
        swallow(() -> tools.updateParcelStatus(FIRST, ParcelStatus.CREATED, "Hub", null));
        swallow(() -> tools.updateParcelStatus(FIRST, ParcelStatus.PICKED_UP, "Hub", null));
        swallow(() -> tools.getParcelHistory("MT-20261218-999999"));

        ParcelHistory again = tools.getParcelHistory(FIRST);
        assertThat(again.events()).hasSize(3);
        assertThat(again.events().subList(0, 2)).isEqualTo(before);
        Map<Long, TrackingEvent> byId = again.events().stream()
                .collect(Collectors.toMap(TrackingEvent::id, Function.identity()));
        for (TrackingEvent event : before) {
            assertThat(byId.get(event.id()).timestamp()).isEqualTo(event.timestamp());
        }
    }

    private static void swallow(Runnable call) {
        try {
            call.run();
        } catch (RuntimeException expected) {
            // Refus attendu : seul l'état des événements importe ici.
        }
    }
}
