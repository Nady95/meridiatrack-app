# Spécification fonctionnelle — MVP du suivi de colis MéridiaTrack

| | |
|---|---|
| **Statut** | Validée par le Product Owner (décisions en section 7) |
| **Date** | 18/12/2026 |
| **Diagrammes** | [Modèle de données](../diagramme-classe.svg) · [Cycle de vie d'un colis](../diagramme-etat.svg) |

## 1. Objet et principe

Cette spécification décrit le cœur applicatif du MVP de MéridiaTrack, l'application de suivi de livraisons de Méridia Express, un transporteur fictif.

Ce cœur reste **volontairement simple** : l'effort du projet porte sur les agents et les serveurs MCP, pas sur la richesse du domaine. Tout ce qui ne figure pas ici est hors du périmètre du MVP.

Toutes les données sont **fictives** : les noms, adresses et numéros de téléphone sont inventés. Aucune donnée réelle ne doit être utilisée, même dans les tests.

## 2. Glossaire

Le code utilise les noms anglais ; les échanges, les user stories et les messages d'erreur utilisent les noms français.

| Français | Code | Définition |
|---|---|---|
| Colis | `Parcel` | Envoi confié à Méridia Express, identifié par son numéro de suivi. |
| Tournée | `Route` | Ensemble ordonné de colis livrés par un livreur à une date donnée. |
| Livreur | `Driver` | Personne qui effectue les tournées dans une zone. |
| Événement de suivi | `TrackingEvent` | Trace horodatée et non modifiable d'un changement de statut d'un colis. |
| Expéditeur | `sender` | Personne ou entreprise qui envoie le colis. |
| Destinataire | `recipient` | Personne à qui le colis est livré. |
| Date de promesse | `promisedDate` | Date de livraison promise au client. |

## 3. Modèle de données

![Diagramme de classes](../diagramme-classe.svg)

### 3.1 Colis (`Parcel`)

| Attribut | Type | Contraintes |
|---|---|---|
| `trackingNumber` | `String` | Identifiant. Format `MT-AAAAMMJJ-NNNNNN` (RG-01). Attribué à la création, jamais modifié. |
| `sender` | `String` | Obligatoire, non vide. |
| `recipient` | `String` | Obligatoire, non vide. |
| `deliveryAddress` | `String` | Obligatoire, non vide. |
| `weight` | `double` | En kg, compris entre 0,1 et 30 inclus (RG-06). |
| `status` | `ParcelStatus` | `CREATED` à la création, puis modifié uniquement selon les transitions de la section 4. |
| `promisedDate` | `LocalDate` | Obligatoire. |

### 3.2 Tournée (`Route`)

| Attribut | Type | Contraintes |
|---|---|---|
| `id` | `long` | Identifiant. |
| `date` | `LocalDate` | Date de la tournée. |
| `driverId` | `long` | Livreur qui effectue la tournée. Doit exister. |
| `parcels` | `List` | Liste **ordonnée** des colis : l'ordre est l'ordre de passage. |

### 3.3 Livreur (`Driver`)

| Attribut | Type | Contraintes |
|---|---|---|
| `id` | `long` | Identifiant. |
| `name` | `String` | Obligatoire. |
| `zone` | `String` | Zone de livraison. |
| `maxWeightCapacity` | `double` | Capacité en kg, strictement positive. Limite le poids total d'une tournée (RG-04). |

### 3.4 Événement de suivi (`TrackingEvent`)

| Attribut | Type | Contraintes |
|---|---|---|
| `id` | `long` | Identifiant. |
| `parcelTrackingNumber` | `String` | Colis concerné. |
| `status` | `ParcelStatus` | Statut **atteint** par le colis. |
| `timestamp` | `Instant` | Horodatage, fixé par le système (jamais fourni par l'appelant). |
| `location` | `String` | Lieu de l'événement. |
| `comment` | `String` | Facultatif. |

Un événement est **immuable** : aucune opération ne permet de le modifier ou de le supprimer (RG-05).

### 3.5 Relations

- Un livreur effectue 0 à n tournées ; une tournée a exactement un livreur.
- Une tournée contient 0 à n colis, dans un ordre donné.
- Un colis génère 0 à n événements de suivi ; un événement concerne exactement un colis.

## 4. Cycle de vie d'un colis

![Diagramme d'états](../diagramme-etat.svg)

Statuts (`ParcelStatus`) : `CREATED`, `PICKED_UP`, `IN_TRANSIT`, `OUT_FOR_DELIVERY`, `DELIVERED`, `FAILED_ATTEMPT`, `RETURNED`.

| Statut de départ | Statuts d'arrivée autorisés |
|---|---|
| `CREATED` | `PICKED_UP` |
| `PICKED_UP` | `IN_TRANSIT` |
| `IN_TRANSIT` | `OUT_FOR_DELIVERY` |
| `OUT_FOR_DELIVERY` | `DELIVERED`, `FAILED_ATTEMPT` |
| `FAILED_ATTEMPT` | `OUT_FOR_DELIVERY`, `RETURNED` |
| `DELIVERED` | aucun (état final) |
| `RETURNED` | aucun (état final) |

**Toute autre transition est refusée** avec une erreur explicite, qui indique le statut actuel et le statut demandé. Par exemple : « Transition interdite pour le colis MT-20261218-000042 : DELIVERED → IN_TRANSIT ». Une demande vers le statut actuel du colis est aussi une transition interdite.

Le cycle `OUT_FOR_DELIVERY` → `FAILED_ATTEMPT` → `OUT_FOR_DELIVERY` représente une nouvelle tentative de livraison. Il est limité par la règle RG-02.

## 5. Règles métier

| Id | Règle |
|---|---|
| **RG-01** | Le numéro de suivi suit le format `MT-AAAAMMJJ-NNNNNN` : `MT-`, la date de création du colis sur 8 chiffres, un tiret, puis 6 chiffres. Il est unique. La séquence `NNNNNN` repart à `000001` chaque jour ; une création refusée ne consomme aucun numéro. |
| **RG-02** | Un colis est retourné à l'expéditeur (`RETURNED`) après **3 tentatives de livraison échouées**, c'est-à-dire 3 passages au statut `FAILED_ATTEMPT`, comptés à partir des événements de suivi. Le retour n'est jamais automatique : il est demandé explicitement, et il est possible dès le 1er échec. Après le 3ᵉ échec, `FAILED_ATTEMPT` → `OUT_FOR_DELIVERY` est refusé : seul `RETURNED` est accepté. |
| **RG-03** | Un colis est **en retard** si sa date de promesse est strictement antérieure à la date du jour et que son statut n'est ni `DELIVERED` ni `RETURNED`. Un colis promis aujourd'hui n'est pas en retard. |
| **RG-04** | Le poids total des colis d'une tournée ne peut pas dépasser la capacité en poids (`maxWeightCapacity`) de son livreur. |
| **RG-05** | Chaque changement de statut crée un événement de suivi horodaté, non modifiable. La création d'un colis crée aussi un premier événement, au statut `CREATED`, sans lieu. |
| **RG-06** | Le poids d'un colis est compris entre 0,1 kg et 30 kg. |

Une règle enfreinte produit une erreur explicite, en français, qui nomme la règle concernée et les valeurs en cause. Aucune donnée n'est modifiée dans ce cas : l'opération est entièrement refusée.

## 6. Fonctionnalités du MVP

### F-01 — Créer un colis

- **Entrée** : expéditeur, destinataire, adresse de livraison, poids, date de promesse.
- **Effet** : le colis est créé au statut `CREATED`, avec un numéro de suivi attribué par le système (RG-01), et un premier événement de suivi `CREATED` est enregistré (RG-05).
- **Sortie** : le colis créé, avec son numéro de suivi.
- **Refus** : champ obligatoire vide, poids hors limites (RG-06).

### F-02 — Consulter l'historique de suivi d'un colis

- **Entrée** : numéro de suivi.
- **Sortie** : le colis (dont son statut actuel) et ses événements de suivi, **du plus ancien au plus récent**.
- **Refus** : numéro de suivi mal formé ; colis introuvable.

### F-03 — Faire évoluer le statut d'un colis

- **Entrée** : numéro de suivi, nouveau statut, lieu, commentaire facultatif.
- **Effet** : le statut change si la transition est autorisée (section 4), et un événement de suivi est créé avec le statut atteint et l'horodatage courant (RG-05). Le changement de statut et la création de l'événement réussissent ou échouent ensemble.
- **Sortie** : le colis mis à jour.
- **Refus** : colis introuvable ; transition interdite ; nouvelle tentative (`OUT_FOR_DELIVERY`) demandée après 3 échecs (RG-02).

### F-04 — Affecter des colis à une tournée

- **Entrée** : identifiant de la tournée, numéros de suivi des colis, dans l'ordre de passage.
- **Prérequis** : les livreurs et les tournées proviennent d'un jeu de données fictif chargé au démarrage (3 livreurs, 4 tournées vides). Le MVP ne permet pas d'en créer.
- **Effet** : les colis sont ajoutés à la fin de la liste ordonnée de la tournée.
- **Colis affectables** : statut `IN_TRANSIT`, ou `FAILED_ATTEMPT` avec moins de 3 échecs. Un colis ne figure que dans une seule tournée par date, mais peut figurer dans des tournées de dates différentes, pour une nouvelle tentative.
- **Refus** : tournée ou colis introuvable ; colis non affectable ; colis déjà dans une tournée de la même date ; numéro en double dans la demande ; capacité du livreur dépassée (RG-04), avec un message qui indique le poids total qui serait atteint et la capacité du livreur. En cas de refus, aucun colis de la demande n'est affecté.

### F-05 — Lister les colis en retard

- **Entrée** : aucune. La date de référence est la date du jour.
- **Sortie** : les colis en retard au sens de RG-03, triés du retard le plus ancien au plus récent (puis par numéro de suivi croissant), avec leur date de promesse et leur statut actuel. Une liste vide n'est pas une erreur.

### F-06 — Calculer des indicateurs

Les indicateurs portent sur **toutes les données**, sans filtre de période.

| Indicateur | Définition |
|---|---|
| **Taux de livraison au premier passage** | Nombre de colis `DELIVERED` qui ne sont jamais passés par `FAILED_ATTEMPT`, divisé par le nombre de colis `DELIVERED`. Exprimé en pourcentage arrondi à une décimale. |
| **Nombre de colis en retard** | Nombre de colis renvoyés par F-05. |
| **Colis par livreur** | Pour chaque livreur, nombre de colis **distincts** affectés à ses tournées. Un livreur sans colis apparaît avec 0. |

Quand le dénominateur d'un taux vaut 0, l'indicateur renvoie « aucune donnée » au lieu de 0 % ou d'une erreur. Les comptages valent simplement 0.

## 7. Décisions du Product Owner

Ces points n'étaient pas tranchés par les sources. Ils ont été arbitrés le 18/12/2026, et les sections 5 et 6 en tiennent déjà compte.

| # | Sujet | Décision | Justification |
|---|---|---|---|
| 1 | RG-01, numérotation | La séquence `NNNNNN` repart à `000001` chaque jour. Le numéro suivant vaut le plus grand `NNNNNN` du jour + 1. Une création refusée ne consomme aucun numéro. | Le préfixe de date garantit déjà l'unicité, et les numéros restent courts et faciles à vérifier dans les tests. |
| 2 | RG-02, retour | Jamais de retour automatique. `FAILED_ATTEMPT` → `RETURNED` est permis dès le 1er échec. Après le 3ᵉ échec, `FAILED_ATTEMPT` → `OUT_FOR_DELIVERY` est refusé avec un message qui cite RG-02. | Une demande produit exactement une transition et un événement (RG-05), conformément au diagramme d'états. |
| 3 | RG-03, colis retournés | Un colis `RETURNED` n'est jamais en retard. | Il a quitté le circuit de livraison : le compter fausserait F-05 et les indicateurs sans permettre aucune action. |
| 4 | RG-03, « dépassée » | En retard à partir du lendemain de la date de promesse (`promisedDate` < date du jour). | La promesse porte sur une journée entière, et la règle est triviale à tester. |
| 5 | RG-05, création | La création génère un premier événement `CREATED`, horodaté par le système, sans lieu. | L'historique (F-02) est complet dès l'origine. |
| 6 | F-04, colis affectables | Seulement `IN_TRANSIT` ou `FAILED_ATTEMPT` (moins de 3 échecs). Une seule tournée par date pour un colis, mais plusieurs dates possibles. Un numéro en double dans une demande la fait refuser. | Ce sont les seuls statuts qui précèdent une mise en livraison, et une nouvelle tentative reste possible le lendemain. |
| 7 | F-04, livreurs et tournées | Jeu de données fictif chargé au démarrage : 3 livreurs et 4 tournées vides. Aucune fonctionnalité de création dans le MVP. | Le cœur reste minimal, et F-04 et F-06 restent testables. |
| 8 | F-06, périmètre | Toutes les données, sans filtre de période ; le taux est arrondi à une décimale. | Pas de validation de période à écrire ni à tester. |

Les valeurs du jeu de données fictif (livreurs, zones, capacités, tournées) sont précisées dans la user story correspondante du backlog.
