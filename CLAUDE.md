# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Projet

`meridiatrack-app` est un serveur MCP (Model Context Protocol) construit avec Spring Boot 4.2.1 et Spring AI 2.1.1. Il expose un backlog de user stories (`backlog-mcp`), ainsi que le suivi de colis MéridiaTrack, en HTTP « streamable » sur `http://127.0.0.1:8080/mcp`.

## Contexte métier

MéridiaTrack est l'application de suivi de livraisons de **Méridia Express**, un transporteur fictif. Le transporteur collecte des colis chez des **expéditeurs**, les achemine via des **plateformes de tri** et les remet aux **destinataires** lors des **tournées** des **livreurs**.

Aujourd'hui, le suivi repose sur des tableurs et des appels téléphoniques. L'application doit permettre de :

- enregistrer les colis et suivre leur statut en temps réel ;
- organiser les tournées des livreurs ;
- informer les destinataires de l'avancement et des retards ;
- fournir aux exploitants des indicateurs de performance.

Utilisez ce vocabulaire (colis, expéditeur, destinataire, plateforme de tri, tournée, livreur, exploitant) dans les user stories, le code et les messages. Toute nouvelle story doit servir l'un de ces quatre objectifs.

## Commandes

Maven est installé globalement (il n'y a pas de wrapper `mvnw`).

```powershell
mvn verify                                                  # compile + tests
mvn test -Dtest=MeridiatrackAppApplicationTests             # une classe de test
mvn test -Dtest=MeridiatrackAppApplicationTests#contextLoads  # une méthode de test
mvn spring-boot:run                                         # lance le serveur sur le port 8080
```

## Versions et dépendances

- La version de Spring AI est fixée **une seule fois**, dans la propriété `spring-ai.version` du `pom.xml`, et elle est importée via `spring-ai-bom`. Ne mettez pas de version sur les artefacts `org.springframework.ai`.
- La version de Spring Boot (parent) doit rester alignée sur celle dont dépend Spring AI. Pour la vérifier, lisez le POM de `spring-ai-starter-mcp-server-webmvc` de la version visée sur Maven Central : `spring-ai-parent` est aplati et n'expose pas `spring-boot.version`.
- Le projet cible Java 17 (`java.version`). Le JDK local est en 21, donc n'utilisez pas d'API postérieures à Java 17.
- Spring Boot 4 utilise **Jackson 3** : importez `tools.jackson.databind.ObjectMapper`, pas `com.fasterxml.jackson`. Les exceptions Jackson 3 sont non vérifiées.
- Dans Spring AI 2.x, les annotations MCP sont dans `org.springframework.ai.mcp.annotation` (`@McpTool`, `@McpToolParam`), et non plus dans `org.springaicommunity.mcp`.

## Architecture MCP

- Le starter `spring-ai-starter-mcp-server-webmvc` démarre automatiquement le serveur MCP sur Spring MVC. Il découvre les outils dans les beans Spring dont les méthodes portent `@McpTool`.
- La configuration est dans `src/main/resources/application.yml` :
  - `spring.ai.mcp.server.*` : protocole `STREAMABLE`, scan des annotations activé (`annotation-scanner.enabled`). L'endpoint garde sa valeur par défaut, `/mcp`, modifiable avec `streamable-http.mcp-endpoint` ;
  - `server.port` ;
  - `backlog.storage.path` : chemin du fichier JSON, relatif au répertoire de lancement ;
  - `meridiatrack.storage.path` : chemin du fichier JSON des colis, relatif au répertoire de lancement (par défaut `data/parcels.json`). Le répertoire `data/` est dans `.gitignore`.
- **Trois packages** sous `com.example` :
  - `meridiatrackapp` contient la classe principale ;
  - `backlogmcp` contient le serveur du backlog ;
  - `meridiatrack` contient le suivi de colis (voir plus bas).

  La classe principale déclare `scanBasePackages = "com.example"`. Sans cela, ni `backlogmcp` ni `meridiatrack` ne seraient scannés.
- **Découpage de `backlogmcp`** :
  - `model` : records `Story` et `SprintSummary`, enum `StoryStatus` ;
  - `service/BacklogService` : toute la logique et la validation, sans aucune dépendance à MCP ;
  - `tools/BacklogTools` : simple façade `@McpTool` qui délègue au service.

  Ajoutez une règle métier dans le service, jamais dans les outils.
- **Package métier `com.example.meridiatrack`** (suivi de colis) : il est organisé comme `backlogmcp` et tourne sur le même serveur MCP.
  - `model` : records `Parcel`, `TrackingEvent`, `ParcelHistory` et `ParcelData` (l'instantané persisté), enum `ParcelStatus` ;
  - `config/ClockConfig` : bean `Clock` ;
  - `service/ParcelService` : toute la logique et la validation, sans dépendance à MCP ;
  - `tools/ParcelTools` : façade `@McpTool` qui délègue au service. Elle expose 3 outils : `create_parcel`, `update_parcel_status` et `get_parcel_history`.
- **Règles métier des colis** : la spécification de référence est `.claude/docs/specs/spec-mvp-suivi-colis.md`. Les règles RG-xx sont appliquées dans `ParcelService`. Au chargement, le service refuse de démarrer si un numéro de suivi est mal formé ou en double, et il ne réécrit pas le fichier.
- **Horloge** : un bean `Clock` au fuseau `Europe/Paris` (`ClockConfig`). Le code lit toujours la date et l'heure via cette `Clock` (`LocalDate.now(clock)`, `Instant.now(clock)`), jamais avec un `now()` sans argument. Les tests utilisent `support/MutableClock`.
- **Gestion des erreurs** : le service lève `IllegalArgumentException` (entrée invalide, story introuvable) ou `IllegalStateException` (transition refusée), avec un message en français. Spring AI convertit ces exceptions en résultat d'outil `isError: true` portant ce message.
- **Persistance** : le fichier JSON est chargé dans le constructeur de `BacklogService`, puis réécrit entièrement à chaque modification (fichier `.tmp`, puis renommage). Les méthodes publiques sont `synchronized`. Le prochain identifiant vaut le plus grand id chargé + 1.
- **Test manuel du serveur** : lancez-le avec `--backlog.storage.path=<fichier temporaire>` pour ne pas modifier `backlog/backlog.json`. Ajoutez aussi `--meridiatrack.storage.path=<fichier temporaire>` pour ne pas modifier `data/parcels.json`.

## Organisation Scrum (agents, commandes, backlog)

Le développement suit des sprints Scrum, avec des sous-agents définis dans `.claude/agents/` et des cérémonies définies dans `.claude/commands/`.

- **Périmètres d'écriture stricts** :
  - `product-owner` n'écrit que dans `backlog/` ;
  - `scrum-master` n'écrit que dans `sprint/` ;
  - `dev-api` écrit le code de production ;
  - `dev-tests` écrit les tests ;
  - `dev-qualite` fait le refactoring et la documentation, avec `Edit` uniquement (sans Bash ni Write).

  Respectez ces périmètres quand vous déléguez une tâche.
- **Cérémonies** : `/sprint-planning`, `/daily`, `/sprint-review`, `/retro`.
  - Le plan de sprint est écrit dans `sprint/current-sprint.md` et la rétrospective dans `sprint/retro.md`.
  - `/sprint-planning` doit **attendre la validation explicite de l'utilisateur** avant tout développement.
- **Backlog** : les outils MCP `list_stories`, `create_story`, `update_story_status`, `delete_story` et `sprint_summary` (fournis par cette application) lisent et modifient `backlog/backlog.json`. Utilisez ces outils plutôt que d'éditer le JSON à la main.
  - `.mcp.json` déclare `backlog-mcp` en `"type": "http"`. Claude Code ne fait que s'y connecter : il ne démarre pas l'application. Celle-ci doit déjà tourner (`mvn spring-boot:run` dans un terminal séparé) **avant** l'ouverture de la session. Sinon le serveur apparaît en « failed » (`ECONNREFUSED`) : lancez alors l'application, puis choisissez **Reconnect** dans `/mcp`.
  - Le port et l'URL doivent rester identiques dans `application.yml` (`server.port`) et dans `.mcp.json`.
- **Hook** (`.claude/settings.json`) : chaque `Edit` ou `Write` lance `mvn -q clean compile`. Une erreur de compilation bloque l'outil (code de sortie 2), donc corrigez-la immédiatement.
  - `clean` vide `target/`. Ne modifiez donc aucun fichier pendant qu'un serveur tourne depuis `target/` (dont `mvn spring-boot:run`) ou pendant qu'un `mvn verify` s'exécute. Pour un serveur qui doit rester actif, lancez une copie du jar placée hors de `target/`.
