# MéridiaTrack

Projet réalisé dans le cadre de la formation **« Développeur augmenté par l'IA »**.

MéridiaTrack est l'application de suivi de livraisons de **Méridia Express**, un transporteur fictif. Le cœur métier reste volontairement simple : l'objectif de la formation est de montrer comment une équipe d'**agents IA** (Claude Code) conçoit, développe et teste une application en suivant un cadre Scrum, et comment des **serveurs MCP** exposent ses fonctionnalités à ces agents.

Toutes les données sont fictives.

## Ce que fait l'application

Une application Spring Boot qui expose deux ensembles d'outils MCP sur `http://127.0.0.1:8080/mcp` (HTTP « streamable ») :

| Domaine | Outils | Données |
|---|---|---|
| **Suivi de colis** | `create_parcel`, `update_parcel_status`, `get_parcel_history` | `data/parcels.json` |
| **Backlog Scrum** | `list_stories`, `create_story`, `update_story_status`, `delete_story`, `sprint_summary` | `backlog/backlog.json` |

Le suivi de colis applique les règles de la spécification : numéro de suivi `MT-AAAAMMJJ-NNNNNN`, cycle de vie à 7 statuts avec des transitions contrôlées, 3 tentatives de livraison au maximum, poids entre 0,1 et 30 kg, et un historique horodaté non modifiable.

## Stack

Java 17 · Spring Boot 4.2.1 · Spring AI 2.1.1 (`spring-ai-starter-mcp-server-webmvc`) · Maven · JUnit 5

## Démarrer

```powershell
mvn verify            # compile et lance les 211 tests
mvn spring-boot:run   # démarre le serveur MCP sur le port 8080
```

Le fichier [.mcp.json](.mcp.json) déclare le serveur auprès de Claude Code (`backlog-mcp`). Claude Code ne fait que s'y connecter : l'application doit être démarrée avant d'ouvrir la session, ou il faut faire **Reconnect** dans `/mcp`.

## Travailler avec les agents

Le développement suit des sprints Scrum, pilotés depuis Claude Code :

- **Agents** ([.claude/agents/](.claude/agents/)) : `product-owner`, `scrum-master`, `dev-api`, `dev-tests`, `dev-qualite`, chacun avec un périmètre d'écriture strict.
- **Cérémonies** ([.claude/commands/](.claude/commands/)) : `/sprint-planning`, `/daily`, `/sprint-review`, `/retro`.
- **Hook** ([.claude/settings.json](.claude/settings.json)) : `mvn clean compile` après chaque modification de fichier.

Le workflow complet est décrit dans [.claude/docs/design/workflow.mmd](.claude/docs/design/workflow.mmd).

## Organisation du dépôt

| Emplacement | Contenu |
|---|---|
| `src/main/java/com/example/meridiatrack/` | Suivi de colis (`model` / `config` / `service` / `tools`) |
| `src/main/java/com/example/backlogmcp/` | Serveur MCP du backlog |
| `src/test/java/` | Tests unitaires et d'intégration |
| [.claude/docs/specs/](.claude/docs/specs/) | Spécification du MVP et décisions du Product Owner |
| [.claude/docs/](.claude/docs/) | Diagrammes de classes et d'états |
| [backlog/](backlog/) | User stories (géré par le serveur MCP) |
| [sprint/](sprint/) | Plan et suivi du sprint en cours |
| [CLAUDE.md](CLAUDE.md) | Consignes pour Claude Code : architecture, conventions, pièges d'API |

## Avancement

Sprint 1 terminé : création de colis, changement de statut, historique et limite des tentatives de livraison (stories 25 à 28). Le sprint 2 portera sur les tournées, les livreurs, les retards et les indicateurs.
