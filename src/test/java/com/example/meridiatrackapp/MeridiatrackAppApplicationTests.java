package com.example.meridiatrackapp;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.meridiatrack.service.ParcelService;
import com.example.meridiatrack.tools.ParcelTools;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Démarrage du contexte complet (T-15). Les deux fichiers de données sont redirigés vers un
 * {@code @TempDir}, pour ne jamais lire ni écrire {@code data/parcels.json} ni
 * {@code backlog/backlog.json}.
 */
@SpringBootTest
class MeridiatrackAppApplicationTests {

    /** Statique : injecté avant le chargement du contexte, donc avant {@code @DynamicPropertySource}. */
    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void storagePaths(DynamicPropertyRegistry registry) {
        registry.add("meridiatrack.storage.path", () -> parcelsFile().toString());
        registry.add("backlog.storage.path", () -> backlogFile().toString());
    }

    private static Path parcelsFile() {
        return tempDir.resolve("parcels.json");
    }

    private static Path backlogFile() {
        return tempDir.resolve("backlog.json");
    }

    @Autowired
    ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context).isNotNull();
    }

    @Test
    void clockBean_estAuFuseauEuropeParis() {
        assertThat(context.getBeansOfType(Clock.class)).hasSize(1);
        assertThat(context.getBean(Clock.class).getZone()).isEqualTo(ZoneId.of("Europe/Paris"));
    }

    @Test
    void parcelServiceEtParcelTools_sontPresents() {
        assertThat(context.getBeansOfType(ParcelService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ParcelTools.class)).hasSize(1);
    }

    @Test
    void cheminsDeStockage_pointentVersLeTempDir() {
        assertThat(context.getEnvironment().getProperty("meridiatrack.storage.path"))
                .isEqualTo(parcelsFile().toString());
        assertThat(context.getEnvironment().getProperty("backlog.storage.path"))
                .isEqualTo(backlogFile().toString());
        // Le démarrage seul n'écrit aucun fichier de données.
        assertThat(parcelsFile()).doesNotExist();
        assertThat(backlogFile()).doesNotExist();
    }
}
