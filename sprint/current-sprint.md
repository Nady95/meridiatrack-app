# Sprint 1 : MéridiaTrack, cœur du suivi de colis

| | |
|---|---|
| **Sprint** | 1 |
| **Statut** | validé par l'utilisateur le 2026-12-18 |
| **Dates** | du lundi 2026-12-21 au vendredi 2027-01-01 (deux semaines). Les 25/12 et 01/01 sont fériés : la revue et la rétrospective ont lieu le 2026-12-31. |
| **Objectif** | Un exploitant peut enregistrer un colis, faire avancer son statut d'étape en étape jusqu'à la livraison ou au retour à l'expéditeur, et consulter à tout moment son historique de suivi complet et non modifiable. |
| **Spécification** | `.claude/docs/specs/spec-mvp-suivi-colis.md` (RG-01, RG-02, RG-05, RG-06 ; F-01, F-02, F-03) |

## 1. Stories engagées

| Ordre | Id | Titre | Priorité | Références | Dépend de |
|---|---|---|---|---|---|
| 1 | 25 | Créer un colis avec un numéro de suivi | 1 | F-01, RG-01, RG-05, RG-06 | aucune |
| 2 | 26 | Faire évoluer le statut d'un colis selon son cycle de vie | 2 | F-03, RG-05 | 25 |
| 3 | 27 | Consulter l'historique de suivi d'un colis | 3 | F-02, RG-01, RG-05 | 25 (et 26 pour le critère 1) |
| 4 | 28 | Limiter les tentatives de livraison à 3 échecs | 4 | F-03, RG-02, RG-05 | 26 |

- **Si la capacité manque**, la 28 est reportée en premier.
- **En réserve**, si le sprint avance plus vite que prévu : la 32, « Lister les colis en retard » (priorité 8, F-05, RG-03). Son découpage ne sera fait que si elle est activée.
- **Reportées au sprint 2** : 29, 30, 31, 33, 34.

## 2. Décisions et conventions (elles s'imposent à toutes les tâches)

### Décisions de l'utilisateur
1. **Exposition**
   - Les opérations sont des outils MCP, dans un nouveau package `com.example.meridiatrack`, organisé en `model` / `service` / `tools` comme `backlogmcp`.
   - Ils tournent sur le même serveur, port 8080. Le scan `com.example` existant suffit.
   - `ParcelService` n'importe rien de MCP. `ParcelTools` ne fait que déléguer.
   - Le serveur backlog n'est **pas modifié**.
2. **Persistance**
   - Un fichier JSON, dont le chemin est donné par `meridiatrack.storage.path` (valeur par défaut : `data/parcels.json`).
   - Le fichier est chargé dans le constructeur. À chaque modification, il est réécrit en entier : écriture dans un `.tmp`, puis `ATOMIC_MOVE`.
   - Les méthodes publiques sont `synchronized`.
   - Le changement de statut et la création de l'événement réussissent ou échouent ensemble. Si l'écriture échoue, la mémoire revient à son état précédent (colis **et** événement).
3. **Horloge**
   - Un bean `Clock` au fuseau `Europe/Paris`.
   - `LocalDate.now(clock)` fournit la date du numéro de suivi, et `Instant.now(clock)` l'horodatage des événements.
   - Aucun appel à `now()` sans horloge. Les tests fournissent leur propre `Clock`.
4. **Lieu**
   - Le lieu est obligatoire à chaque changement de statut. Un lieu `null`, vide ou blanc est refusé avec « Le lieu est obligatoire ».
   - L'événement CREATED a un lieu `null`.
   - Le commentaire est facultatif. Un commentaire blanc est enregistré comme `null`.

### Conventions
- **Messages d'erreur**
  - Les messages donnés sans « par exemple » dans les critères sont **exacts** :
    - `Colis introuvable : <numéro>`
    - `Transition interdite pour le colis <numéro> : X → Y` (avec la flèche U+2192)
  - Pour les messages donnés avec « par exemple », les tests vérifient le code de la règle (`RG-xx`) et la valeur en cause.
- **Nombres** : ils sont formatés avec `Locale.ROOT` (« 30.5 kg », « 0.05 kg »).
- **Format du numéro**
  - Il est contrôlé par `^MT-\d{8}-\d{6}$`, sensible à la casse.
  - Ce contrôle a lieu dans toute opération qui reçoit un numéro, **avant** la recherche du colis. `null` ou une chaîne vide est un numéro mal formé.
  - Le message contient « mal formé » et rappelle le format `MT-AAAAMMJJ-NNNNNN`.
- **Ordre des événements** : par horodatage, puis par identifiant (ordre d'insertion). Avec une horloge figée, l'identifiant départage.
- **Ordre des contrôles d'un changement de statut**
  1. Entrées : format du numéro, statut non nul, lieu.
  2. Colis existant.
  3. Table des transitions, y compris X → X.
  4. RG-02.

  RETURNED → OUT_FOR_DELIVERY donne donc « Transition interdite ».
- **Numérotation (RG-01)**
  - Le numéro vaut le plus grand `NNNNNN` du jour + 1, calculé **à partir des colis existants**. Il n'y a pas de compteur à part.
  - Une création refusée, ou dont l'écriture a échoué, ne consomme donc aucun numéro.
- **Événements** : l'identifiant suivant vaut le plus grand identifiant chargé + 1.
- **Rôles** : aucune notion de rôle ni d'authentification.
- **Exceptions**
  - `IllegalArgumentException` : entrée invalide, colis introuvable.
  - `IllegalStateException` : transition interdite, RG-02.
  - Messages en français.
- **Données** : toutes les données de test sont fictives (celles des critères).
- **Techniques**
  - Java 17.
  - Jackson 3 (`tools.jackson.databind.ObjectMapper`).
  - `org.springframework.ai.mcp.annotation.McpTool` et `McpToolParam`.
  - Pas de version sur les artefacts `org.springframework.ai`.

## 3. Découpage en tâches

Les chemins de production sont relatifs à `src/main/java/com/example/meridiatrack/`, et les chemins de test à `src/test/java/com/example/meridiatrack/`.

### Socle transverse

| Id | Agent | Fichiers / classes | Dépend de | Terminé quand |
|---|---|---|---|---|
| T-01 | dev-api | `model/ParcelStatus` (enum à 7 valeurs) ; records `model/Parcel` (avec `withStatus`), `model/TrackingEvent`, `model/ParcelHistory(Parcel parcel, List<TrackingEvent> events)` et `model/ParcelData(List<Parcel> parcels, List<TrackingEvent> events)`, l'instantané persisté | aucune | Ça compile. Les listes sont copiées avec `List.copyOf` dans les constructeurs compacts. Les champs suivent exactement la spec §3.1 et §3.4. Le modèle ne contient aucune règle métier. |
| T-02 | dev-api | `config/ClockConfig` : `@Bean Clock clock()` qui renvoie `Clock.system(ZoneId.of("Europe/Paris"))` | aucune | Un seul bean `Clock` dans le contexte, au fuseau `Europe/Paris`. |
| T-03 | dev-api | `src/main/resources/application.yml` : bloc `meridiatrack.storage.path: data/parcels.json`, avec un commentaire ; `.gitignore` : ajout de `data/` | aucune | La propriété est présente. Le bloc `backlog.*`, le port et la configuration MCP ne changent pas. |
| T-04 | dev-api | `service/ParcelService` (socle) : constructeur `(ObjectMapper, Clock, @Value("${meridiatrack.storage.path:data/parcels.json}") String)`, `load()`, `save()` atomique, calcul de `nextEventId`, helpers privés `requireValidTrackingNumber` et `findParcel` (« Colis introuvable : … ») | T-01, T-03 | Démarre sans fichier. Recharge un fichier existant (colis et événements). Écrit `LocalDate` et `Instant` en ISO-8601. Ne laisse aucun `.tmp` après écriture. Ne dépend pas de MCP. |
| T-05 | dev-tests | `support/MutableClock` : `Clock` réglable (`setInstant` et `plusDays`, zone `Europe/Paris`), plus une fabrique de service de test sur un fichier `@TempDir` | aucune (T-04 pour la fabrique) | Utilisables par T-07, T-09, T-11, T-13 et T-14. Aucun accès à `data/` ni à `backlog/`. |

### Story 25 : créer un colis

| Id | Agent | Fichiers / classes | Dépend de | Terminé quand |
|---|---|---|---|---|
| T-06 | dev-api | `ParcelService.createParcel(String sender, String recipient, String deliveryAddress, Double weight, String promisedDate)` et outil `tools/ParcelTools#createParcel`, nommé `create_parcel` | T-02, T-04 | (1) Les contrôles se font dans cet ordre : expéditeur, destinataire, adresse (« L'expéditeur est obligatoire », « Le destinataire est obligatoire », « L'adresse de livraison est obligatoire »), poids obligatoire, RG-06, date de promesse obligatoire puis parsable en ISO. (2) La borne RG-06 s'écrit `!(w >= 0.1 && w <= 30)`, pour rejeter aussi NaN. Message : « RG-06 : le poids 30.5 kg est hors limites (0,1 à 30 kg) ». (3) Le colis est créé au statut CREATED et ses chaînes sont nettoyées avec `strip()`. (4) Un événement CREATED est créé, avec un lieu et un commentaire `null`. (5) Si l'écriture échoue, le colis et l'événement sont retirés. (6) L'outil est documenté (entrées, sortie, erreurs) et délègue sans logique. |
| T-07 | dev-tests | `service/ParcelServiceCreateTest` | T-05, T-06 | Les critères 25-CA1 à 25-CA5 sont couverts (voir la matrice §4). Pour chaque refus, on vérifie qu'aucun colis ni événement n'a été ajouté, y compris dans le fichier. Les tests sont verts. |

### Story 26 : faire évoluer le statut

| Id | Agent | Fichiers / classes | Dépend de | Terminé quand |
|---|---|---|---|---|
| T-08 | dev-api | `ParcelService.changeStatus(String trackingNumber, ParcelStatus newStatus, String location, String comment)` ; table des transitions en `EnumMap` **dans le service** ; outil `update_parcel_status` | T-06 | (1) L'ordre des contrôles est celui du §2. (2) Messages exacts : « Le nouveau statut est obligatoire », « Le lieu est obligatoire », « Colis introuvable : … », « Transition interdite pour le colis … : X → Y ». (3) Le colis et l'événement sont mis à jour ensemble, avec un retour arrière des deux si l'écriture échoue. (4) La méthode renvoie le colis mis à jour. (5) Elle prévoit un point d'insertion pour RG-02 (T-12). |
| T-09 | dev-tests | `service/ParcelServiceStatusTest` (dont un test paramétré sur la matrice 7×7 des transitions) | T-05, T-08 | 26-CA1 à 26-CA5 sont couverts. Les cas suivants sont aussi testés : lieu `null`, vide et blanc refusé ; aucune transition depuis DELIVERED ni RETURNED ; aucune donnée modifiée après chaque refus. |

### Story 27 : consulter l'historique

| Id | Agent | Fichiers / classes | Dépend de | Terminé quand |
|---|---|---|---|---|
| T-10 | dev-api | `ParcelService.getHistory(String trackingNumber)`, qui renvoie `ParcelHistory` ; outil `get_parcel_history` | T-06 (T-08 pour les tests) | Le format est contrôlé avant la recherche. Les événements sont filtrés par colis et triés par horodatage puis par identifiant. La liste renvoyée est non modifiable. Aucune méthode, dans le service ou les outils, ne modifie ni ne supprime un événement. |
| T-11 | dev-tests | `service/ParcelServiceHistoryTest` et `tools/ParcelToolsContractTest` (par réflexion : la liste exacte des méthodes `@McpTool` de `ParcelTools` est `create_parcel`, `update_parcel_status`, `get_parcel_history`) | T-05, T-08, T-10 | 27-CA1 à 27-CA5 sont couverts. On vérifie en plus que, avec une horloge figée, l'identifiant départage l'ordre, et que l'historique est identique après rechargement du fichier. |

### Story 28 : 3 tentatives au maximum (RG-02)

| Id | Agent | Fichiers / classes | Dépend de | Terminé quand |
|---|---|---|---|---|
| T-12 | dev-api | `ParcelService.changeStatus` : contrôle RG-02 placé **après** la table des transitions | T-08 | (1) Le nombre d'échecs est le nombre d'événements FAILED_ATTEMPT **du colis**. (2) S'il atteint 3 ou plus, FAILED_ATTEMPT → OUT_FOR_DELIVERY lève `IllegalStateException` avec « RG-02 : le colis <n> a atteint <k> tentatives échouées ; seul le retour à l'expéditeur (RETURNED) est possible ». (3) Il n'y a jamais de passage automatique à RETURNED. (4) FAILED_ATTEMPT → RETURNED est permis dès le 1er échec. |
| T-13 | dev-tests | `service/ParcelServiceDeliveryAttemptsTest` | T-05, T-10, T-12 | 28-CA1 à 28-CA5 sont couverts. On vérifie en plus que le compteur d'échecs est correct après rechargement du fichier. |

### Transverses : qualité, intégration, documentation

| Id | Agent | Fichiers / classes | Dépend de | Terminé quand |
|---|---|---|---|---|
| T-14 | dev-tests | `service/ParcelServicePersistenceTest` | T-05, T-08 | (1) Rechargement : colis, événements, numérotation et `nextEventId` sont restaurés. (2) Écriture atomique : le JSON est valide et aucun `.tmp` ne reste. (3) **Échec d'écriture simulé**, en créant un **répertoire** nommé `parcels.json.tmp` dans le `@TempDir`. Pour `createParcel` et pour `changeStatus`, une exception est levée, la mémoire est inchangée (statut **et** événements) et le numéro n'est pas consommé. |
| T-15 | dev-tests | `src/test/java/com/example/meridiatrackapp/MeridiatrackAppApplicationTests` | T-02, T-03, T-04 | (1) `@DynamicPropertySource` (ou `properties`) pointe `meridiatrack.storage.path` **et** `backlog.storage.path` vers un `@TempDir`. (2) Le contexte démarre. (3) Le bean `Clock` a la zone `Europe/Paris`. (4) Les beans `ParcelService` et `ParcelTools` sont présents. (5) Ni `data/parcels.json` ni `backlog/backlog.json` ne sont modifiés. |
| T-16 | dev-tests | Vérification de bout en bout par HTTP. Script jetable dans le scratchpad, **hors du dépôt** | T-10, T-12, T-15 | (1) Lancer `mvn spring-boot:run` avec `--server.port=18080 --meridiatrack.storage.path=<tmp> --backlog.storage.path=<copie tmp>`. (2) Appeler `initialize` (récupérer `Mcp-Session-Id`), `notifications/initialized`, puis `tools/list`, qui expose les 3 outils colis et les outils backlog. (3) `create_parcel` renvoie un numéro `MT-<date Paris>-000001`. (4) Enchaîner `update_parcel_status` de PICKED_UP jusqu'à DELIVERED. (5) `get_parcel_history` renvoie les événements dans l'ordre. (6) Un appel invalide renvoie `isError: true` avec le message français. (7) Consigner le résultat dans le suivi des daily. |
| T-17 | dev-qualite | Revue de `com.example.meridiatrack` (Edit uniquement) | T-06 à T-14, T-19 | (1) Aucune logique dans `ParcelTools`. (2) Aucune API postérieure à Java 17. (3) Aucun import `com.fasterxml`. (4) Pas de `now()` sans `Clock`. (5) Messages conformes au §2. (6) Javadoc des classes publiques. (7) `mvn verify` reste vert. |
| T-18 | dev-qualite | `CLAUDE.md` (Edit) | T-16, T-17 | Ajouts : package `meridiatrack` et son découpage, les 3 outils, la propriété `meridiatrack.storage.path`, le bean `Clock` (Europe/Paris), la consigne de test manuel avec un fichier temporaire. |
| T-19 | dev-api, puis dev-tests | dev-api : `service/ParcelService#load()`. dev-tests : `service/ParcelServicePersistenceTest`. Ajoutée le 2026-12-18 sur décision de l'utilisateur. | T-16 | (1) `load()` contrôle le numéro de chaque colis chargé avec `^MT-\d{8}-\d{6}$`. Un numéro mal formé fait échouer le démarrage avec une `IllegalStateException` : « Impossible de lire les colis `<chemin>` : numéro mal formé `<n>` ». Le fichier n'est pas réécrit. (2) Un test démarre sur un fichier préchargé qui contient un numéro mal formé, par exemple `MT-20261218-12AB`. Il vérifie le type, le message (« Impossible de lire les colis », « mal formé » et le numéro) et que le fichier est inchangé. (3) `fichierCorrompu_demarrageRefuse_etFichierNonEcrase` vérifie `IllegalStateException` et « Impossible de lire les colis », et son commentaire obsolète est corrigé. (4) `mvn verify` est vert. |

Le statut des stories est mis à jour par la **session principale**, avec l'outil MCP `update_story_status` : passage à `IN_PROGRESS` au démarrage de chaque story, puis à `DONE` après validation de ses tests. Aucun agent de développement n'édite `backlog/backlog.json`.

## 4. Couverture des critères d'acceptation

| Critère | Résumé | Tâche de test |
|---|---|---|
| 25-CA1 | Premier colis du 2026-12-18 : `MT-20261218-000001`, statut CREATED, 1 événement CREATED horodaté par l'horloge | T-07 (et T-11 pour l'événement) |
| 25-CA2 | `MT-20261217-000005` la veille et 2 colis le 18 donnent `…-000003`, puis le 19 donne `MT-20261219-000001` | T-07 (avec `MutableClock`) ; T-07 (même cas à partir d'un fichier préchargé, `ca2_aPartirDUnFichierPrecharge_…`) |
| 25-CA3 | Poids de 0,1 et de 30 kg acceptés | T-07 |
| 25-CA4 | Poids de 0,05 et de 30,5 kg refusés (« RG-06 » et la valeur), aucun colis, numéro non consommé | T-07 ; T-14 (non-consommation après un échec d'écriture) |
| 25-CA5 | Destinataire blanc ou date de promesse absente : « Le destinataire est obligatoire » et message sur la date, rien d'enregistré | T-07 |
| 26-CA1 | CREATED → PICKED_UP, avec le lieu, le commentaire, l'horodatage système et le colis renvoyé | T-09 |
| 26-CA2 | OUT_FOR_DELIVERY → FAILED_ATTEMPT, et OUT_FOR_DELIVERY → DELIVERED | T-09 |
| 26-CA3 | DELIVERED → IN_TRANSIT : message exact, statut et événements inchangés | T-09 |
| 26-CA4 | CREATED → IN_TRANSIT et CREATED → CREATED refusés, sans événement | T-09 (matrice 7×7) |
| 26-CA5 | `MT-20261218-999999` donne exactement « Colis introuvable : MT-20261218-999999 », aucune modification | T-09 |
| 27-CA1 | Historique CREATED, PICKED_UP, IN_TRANSIT : tous les champs du colis, puis 3 événements ordonnés | T-11 ; T-16 (HTTP) |
| 27-CA2 | Colis neuf : exactement 1 événement CREATED | T-11 |
| 27-CA3 | `MT-2026-1218-01`, `mt-20261218-000001` et `""` donnent « mal formé » et `MT-AAAAMMJJ-NNNNNN` | T-11 |
| 27-CA4 | `MT-20261218-999999` donne « Colis introuvable : … » | T-11 |
| 27-CA5 | Aucune opération ne modifie ni ne supprime un événement ; mêmes événements et mêmes horodatages au deuxième appel | T-11 (`ParcelToolsContractTest`, liste non modifiable, égalité des deux appels) |
| 28-CA1 | 1 échec, puis OUT_FOR_DELIVERY accepté, avec un événement | T-13 |
| 28-CA2 | 1 échec, puis RETURNED avec « Refus du destinataire » accepté | T-13 |
| 28-CA3 | 3 échecs, puis OUT_FOR_DELIVERY refusé (« RG-02 », « 3 »), statut inchangé, sans événement | T-13 |
| 28-CA4 | 3ᵉ échec : statut toujours FAILED_ATTEMPT (pas de retour automatique) ; RETURNED ensuite accepté | T-13 |
| 28-CA5 | RETURNED → OUT_FOR_DELIVERY donne exactement « Transition interdite pour le colis <n> : RETURNED → OUT_FOR_DELIVERY » | T-13 |

## 5. Ordre d'exécution recommandé

| Étape | Tâches | Parallélisme |
|---|---|---|
| 1 | T-01, T-02, T-03 (dev-api) | T-05 (dev-tests, `MutableClock`) **en parallèle** |
| 2 | T-04 (socle de persistance) | T-15 (dev-tests) peut démarrer dès la fin de T-04 |
| 3 | T-06 (story 25) | aucun |
| 4 | T-08 (story 26) | **en parallèle** de T-07 (tests de la 25) |
| 5 | T-10 (story 27) | **en parallèle** de T-09 (tests de la 26) et de T-14 (persistance) |
| 6 | T-12 (story 28) | **en parallèle** de T-11 (tests de la 27) |
| 7 | T-13 (tests de la 28) | aucun |
| 8 | T-16 (bout en bout HTTP) | aucun : aucun Edit ni Write pendant que le serveur de T-16 tourne |
| 9 | T-19 (validation des numéros au chargement) : dev-api, puis dev-tests | aucun |
| 10 | T-17 (revue qualité), puis `mvn verify` lancé par un agent qui a Bash | aucun |
| 11 | T-18 (`CLAUDE.md`), puis `mvn verify` final et mise à jour des statuts dans le backlog | aucun |

Si la capacité manque, on retire T-12 et T-13 et on reporte la 28. Le critère 28-CA5 et l'absence de retour automatique restent alors couverts en partie par la matrice de T-09.

## 6. Definition of Done du sprint
- [x] `mvn verify` réussit (compilation, puis tous les tests verts). 211 tests, 0 échec (2026-12-18).
- [x] Chaque critère de 25 à 28 est couvert par au moins un test nommé dans la matrice du §4 (20 critères sur 20).
- [x] Les 3 outils MCP colis sont vérifiés par appel HTTP réel (T-16), y compris un cas d'erreur `isError: true`.
- [x] Le serveur backlog fonctionne toujours : ses outils sont listés et répondent dans T-16.
- [x] La revue qualité (T-17) est faite et `CLAUDE.md` est à jour (T-18).
- [x] Aucun fichier de données réel n'a été modifié par les tests. Aucune donnée réelle n'est utilisée.
- [x] Les stories terminées sont à `DONE` dans le backlog (via `update_story_status`) : 25, 26, 27 et 28. Une story non terminée reste à `IN_PROGRESS` ou passe à `BLOCKED`, avec sa raison dans le suivi.

## 7. Risques et points de vigilance

| Risque | Impact | Mesure |
|---|---|---|
| Le hook `mvn -q clean compile` se lance à chaque Edit ou Write. | `clean` vide `target/classes` sous un `spring-boot:run` en cours : le serveur plante (`NoClassDefFoundError`) ou sert du code périmé. | **Aucun Edit ni Write** pendant T-16. Pour T-16, lancer le serveur, tester, l'arrêter, puis reprendre les modifications. |
| Le serveur `backlog-mcp` de `.mcp.json` (port 8080) est lancé depuis ce même projet. | Le même hook peut le casser en cours de sprint. Il n'expose les outils colis qu'après un redémarrage. | Pour les cérémonies, lancer le serveur backlog depuis un jar **copié hors de `target/`**. Faire T-16 sur le port **18080**. Redémarrer le serveur backlog en fin de sprint. |
| Le hook ne compile que `src/main`. | Une erreur de compilation dans `src/test` n'apparaît qu'à `mvn verify`. | dev-tests lance `mvn verify` (ou `mvn test -Dtest=…`) à la fin de chaque tâche de test. |
| Plusieurs agents en parallèle déclenchent des `clean` concurrents. | Verrous de fichiers sous Windows et faux échecs du hook. | Le parallélisme du §5 est limité à un agent de production et un agent de test. En cas d'échec du hook, relancer avant de conclure à une erreur. |
| `contextLoads` lit et pourrait écrire `data/parcels.json`. | Pollution des données réelles. | T-15 isole les deux chemins dans un `@TempDir`. Les tests de service construisent `ParcelService` directement sur `@TempDir`. |
| Sérialisation `Instant` et `LocalDate` avec Jackson 3. | Format numérique ou erreur au rechargement. | T-04 vérifie le format ISO-8601. T-14 vérifie l'aller-retour. |
| Paramètre de date dans un outil MCP. | Le schéma JSON d'un `LocalDate` est peu clair pour le client. | L'outil reçoit une `String` ISO (`AAAA-MM-JJ`). Le parsing et son message d'erreur sont dans le service. |
| Horloge figée dans les tests. | Horodatages identiques entre événements. | Le tri départage par identifiant (convention du §2). Ce cas est testé dans T-11. |
| `ATOMIC_MOVE` sous Windows. | Échec si le fichier est verrouillé (éditeur, antivirus). | Le retour arrière en mémoire est couvert par T-14. Le message d'erreur nomme le fichier. |
| Le serveur MCP s'appelle `backlog-mcp` mais exposera aussi les outils colis. | Confusion de nommage. | Hors périmètre (le serveur backlog n'est pas modifié). À noter pour la rétrospective. |
| Plus de 999 999 colis le même jour. | Débordement du numéro. | Hors MVP : lever une `IllegalStateException` explicite. Pas de test dédié. |

## 8. Suivi quotidien (`/daily`)

| Date | Fait | À faire | Blocages |
|---|---|---|---|
| 2026-12-18 | Démarrage anticipé (début prévu le 21/12). **dev-api** : T-01, T-02, T-03, T-04, T-06, T-08, T-10 et T-12 terminés, plus un correctif hors plan : `load()` et `save()` enveloppent `JacksonException` (« Impossible de lire les colis `<chemin>` »). **dev-tests** : T-05, T-07, T-09, T-11, T-13, T-14 et T-15 terminés ; `mvn verify` : 195 tests, 0 échec ; la table compte 7 transitions autorisées, conformément à la spec §4. T-16 terminé : vérification HTTP réussie (voir ci-dessous). **Backlog** : stories 25, 26, 27 et 28 passées à DONE (`update_story_status`). Fin de journée : T-16, T-17, T-18, T-19 terminés ; mvn verify final : 211 tests, 0 échec ; DoD du sprint remplie, sprint prêt pour /sprint-review (revue anticipée décidée par l'utilisateur). | **dev-api** puis **dev-tests** : T-19 (validation des numéros au chargement, test associé, resserrement du test du fichier corrompu et correction de son commentaire obsolète). **dev-qualite** : T-17 après T-19, puis T-18. **Après T-17** : `mvn verify` relancé par un agent qui a Bash. **Décisions de l'utilisateur** : T-19 ajoutée au sprint ; revue anticipée (périmètre inchangé, pas d'activation de la story 32) ; tests de message exact RG-02/RG-06 conservés (à noter en rétro). | Aucun blocage. Points non bloquants : (1) `load()` ne valide pas les numéros chargés, d'où une `NumberFormatException` possible dans `nextTrackingNumber` (traité par T-19) ; (2) les tests `ca3_messageDeLExempleDuCritere` (RG-02) et `ca4_messageExempleDuCritere` (RG-06) vérifient le message exact, ce qui est plus strict que la convention §2 (conservés) ; (3) erreurs de compilation passagères du hook pendant le travail en parallèle, sans impact durable ; (4) le serveur backlog (8080) tourne depuis un jar de la session Claude, à relancer par l'utilisateur en fin de sprint ; (5) messages d'erreur MCP en double dans `content[0].text` (comportement de Spring AI), à noter pour la rétro. |
| 2026-12-21 | | | |
| 2026-12-22 | | | |
| 2026-12-23 | | | |
| 2026-12-24 | | | |
| 2026-12-28 | | | |
| 2026-12-29 | | | |
| 2026-12-30 | | | |
| 2026-12-31 | | | |

> **Note du 2026-12-18 : avance sur le calendrier et revue anticipée.** Le sprint a démarré le 2026-12-18, soit 3 jours avant la date prévue (lundi 2026-12-21). Ce jour-là, toutes les tâches de production (T-01 à T-04, T-06, T-08, T-10, T-12), toutes les tâches de test (T-05, T-07, T-09, T-11, T-13, T-14, T-15) et la vérification HTTP (T-16) sont terminées, et les 4 stories engagées sont à DONE. Sur décision de l'utilisateur, la revue de sprint et la rétrospective sont **anticipées** : elles auront lieu dès que T-17, T-18 et T-19 seront terminées et que `mvn verify` sera vert, sans attendre le 2026-12-31. Le périmètre reste inchangé : la story 32, en réserve, n'est **pas** activée.

### État des tâches

| Tâche | Statut | Commentaire |
|---|---|---|
| T-01 | Terminé (2026-12-18) | `ParcelStatus` (7 valeurs), `Parcel` avec `withStatus`, `TrackingEvent`, `ParcelHistory` et `ParcelData` avec `List.copyOf`. |
| T-02 | Terminé (2026-12-18) | `config/ClockConfig` : `Clock.system(Europe/Paris)` ; bean unique, vérifié par T-15. |
| T-03 | Terminé (2026-12-18) | `meridiatrack.storage.path: data/parcels.json` avec un commentaire ; `data/` ajouté à `.gitignore`. |
| T-04 | Terminé (2026-12-18) | Persistance atomique (`.tmp` puis `ATOMIC_MOVE`), `nextEventId` = plus grand id chargé + 1. Hors plan : `JacksonException` enveloppée dans `load()` et `save()`. |
| T-05 | Terminé (2026-12-18) | `support/MutableClock`, `TestParcelServices` (sur `@TempDir`), `ParcelLifecycle`. |
| T-06 | Terminé (2026-12-18) | `createParcel` et outil `create_parcel`. |
| T-07 | Terminé (2026-12-18) | `ParcelServiceCreateTest` : 39 tests, 25-CA1 à 25-CA5 (y compris le cas 25-CA2 à partir d'un fichier préchargé). |
| T-08 | Terminé (2026-12-18) | `changeStatus`, table `EnumMap` (7 transitions), outil `update_parcel_status`. |
| T-09 | Terminé (2026-12-18) | `ParcelServiceStatusTest` : 86 tests, dont la matrice 7×7 (49 cas) ; 26-CA1 à 26-CA5. |
| T-10 | Terminé (2026-12-18) | `getHistory` et outil `get_parcel_history` ; liste non modifiable. |
| T-11 | Terminé (2026-12-18) | `ParcelServiceHistoryTest` (25 tests) et `ParcelToolsContractTest` (6 tests) ; 27-CA1 à 27-CA5. |
| T-12 | Terminé (2026-12-18) | RG-02 par `requireDeliveryAttemptsLeft` après la table des transitions ; constante `MAX_FAILED_ATTEMPTS`. |
| T-13 | Terminé (2026-12-18) | `ParcelServiceDeliveryAttemptsTest` : 21 tests ; 28-CA1 à 28-CA5 et compteur vérifié après rechargement. |
| T-14 | Terminé (2026-12-18) | `ParcelServicePersistenceTest` : 14 tests, dont l'échec d'écriture simulé (répertoire `parcels.json.tmp`). Le test du fichier corrompu a été resserré dans T-19, qui a porté la classe à 30 tests. |
| T-15 | Terminé (2026-12-18) | `MeridiatrackAppApplicationTests` : 4 tests ; les deux chemins de stockage pointent vers un `@TempDir`. |
| T-16 | Terminé (2026-12-18) | 8 outils exposés ; création → DELIVERED, historique (5 événements ordonnés), erreurs Transition interdite / RG-06 / mal formé et RG-02 + RETURNED vérifiés en isError ; serveur 18080 arrêté, aucun fichier réel modifié. Remarque : les messages d'erreur MCP apparaissent en double dans content[0].text (comportement de Spring AI, déjà observé sur le serveur backlog) — non bloquant, à noter pour la rétro. |
| T-17 | Terminé (2026-12-18) | Revue OK sur les 7 points ; Javadoc complétée (modèle, `ClockConfig`, `ParcelService`, `ParcelTools`) ; duplication retirée dans des méthodes privées (`isWellFormed`, `eventsOf`) ; aucun changement de comportement. `mvn verify` relancé par la session principale : vert. |
| T-18 | Terminé (2026-12-18) | `CLAUDE.md` complété : package `meridiatrack`, 3 outils colis, `delete_story`, `meridiatrack.storage.path`, `Clock` Europe/Paris, refus au chargement, précautions du hook ; intitulé « Trois packages » corrigé. |
| T-19 | Terminé (2026-12-18) | `load()` refuse un numéro mal formé ou en double (« Impossible de lire les colis `<chemin>` : numéro mal formé « n » » / « … numéro en double « n » »), mémoire vide en cas d'échec ; `ParcelServicePersistenceTest` passe à 30 tests (16 ajoutés) ; test du fichier corrompu resserré (`IllegalStateException`, message et cause `JacksonException`). Ajoutée le 2026-12-18 sur décision de l'utilisateur. |

### Résultat de la vérification HTTP (T-16)

| # | Vérification | Résultat | Observé |
|---|---|---|---|
| 1 | tools/list | OK | 8 outils : create_parcel, update_parcel_status, get_parcel_history, list_stories, create_story, update_story_status, delete_story, sprint_summary |
| 2 | create_parcel | OK | MT-20261218-000001, CREATED |
| 3 | update_parcel_status PICKED_UP → IN_TRANSIT → OUT_FOR_DELIVERY → DELIVERED | OK | toutes acceptées, accents corrects |
| 4 | get_parcel_history | OK | 5 événements ordonnés, CREATED sans lieu |
| 5a | DELIVERED → IN_TRANSIT | OK | isError : « Transition interdite pour le colis MT-20261218-000001 : DELIVERED → IN_TRANSIT » |
| 5b | poids 30.5 | OK | isError : « RG-06 : le poids 30.5 kg est hors limites (0,1 à 30 kg) » (aucun numéro consommé) |
| 5c | numéro mt-20261218-000001 | OK | isError : « Numéro de suivi mal formé … (format attendu : MT-AAAAMMJJ-NNNNNN) » |
| 6 | RG-02 sur MT-20261218-000002 | OK | après 3 échecs, OUT_FOR_DELIVERY refusé (RG-02, 3) ; RETURNED accepté ; 10 événements, aucun pour le refus |
| 7 | sprint_summary (copie du backlog) | OK | total 10 : TODO 6, DONE 4 |

Conditions : serveur lancé depuis une copie du jar hors de target/, port 18080, fichiers de données temporaires ; backlog/backlog.json inchangé (même SHA-256), data/ absent.

## 9. Points pour la rétrospective

- **Messages d'erreur MCP en double** : le message apparaît deux fois dans `content[0].text`. C'est un comportement de Spring AI, déjà observé sur le serveur backlog.
- **Deux tests de message exact** (`ca3_messageDeLExempleDuCritere` pour RG-02, `ca4_messageExempleDuCritere` pour RG-06) : ils sont plus stricts que la convention §2. Ils ont été conservés sur décision de l'utilisateur et seront à adapter si un message est reformulé.
- **Frictions du hook `mvn clean compile` en parallèle** : erreurs de compilation passagères, dont un `mvn verify` faussement rouge pendant une écriture concurrente.
- **Serveur backlog dépendant d'un jar de la session Claude** : il doit être relancé par l'utilisateur, depuis un jar copié hors de `target/`.
- **Limites hors périmètre relevées par dev-tests et dev-qualite** :
  - une date impossible est acceptée dans un numéro chargé ;
  - les événements ne sont pas validés au chargement ;
  - la plage « 0,1 à 30 kg » est écrite en dur dans le message RG-06.
- **Erreur de consigne « 8 transitions »** : la spec en compte 7. dev-tests l'a relevée et a appliqué la spec.
