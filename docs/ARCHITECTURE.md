# Architecture — Steal a Spawner

## État actuel (phase 1.4)

```
StealASpawner/
├── .github/workflows/build.yml       CI : build (compilation, tests, checkDocs, JAR) + intégration MariaDB 11.8 / 10.11
├── build.gradle.kts                  Build Gradle (Kotlin DSL), bibliothèques d'exécution, source set integrationTest
├── settings.gradle.kts, gradle.properties
├── gradlew, gradlew.bat, gradle/     Wrapper Gradle 9.9.2
├── gradle/docs-check.gradle.kts      Tâche checkDocs (contrôle de la documentation)
├── gitbook-docs.yaml, .gitbook.yaml  GitBook Git Sync
├── gitbook/                          Wiki officiel (anglais), voir docs/DOCUMENTATION.md
├── src/
│   ├── main/java/com/stealaspawner/
│   │   ├── StealASpawnerPlugin.java        Racine de composition : construit, déclare le cycle de vie, injecte
│   │   ├── core/                           Fondations techniques (phase 1.4) ; ne dépend que de logging
│   │   │   ├── service/                    ServiceKey, ServiceRegistry (registre typé par instance)
│   │   │   ├── lifecycle/                  ServiceDefinition, ServiceLifecycleManager, ServiceState, ServiceSnapshot,
│   │   │   │                               LifecycleException, Availability, PluginReadiness
│   │   │   ├── execution/                  ServerThreadExecutor, TaskScope, ScopeClosedException
│   │   │   └── result/                     OperationStatus, OperationResult
│   │   ├── config/                         Configuration YAML (phase 1.2) + DatabaseConfiguration, Secret,
│   │   │                                   DatabaseConfigValidator (phase 1.3)
│   │   ├── database/
│   │   │   ├── DatabaseService.java        API publique asynchrone pour les autres modules
│   │   │   ├── DatabaseManager.java        Cycle de vie : init asynchrone, états, surveillance, arrêt borné
│   │   │   ├── DatabaseState.java          DISABLED, INITIALIZING, READY, DEGRADED, FAILED, SHUTTING_DOWN, STOPPED
│   │   │   ├── DatabaseHealth.java         Diagnostic en mémoire, sans secret
│   │   │   ├── DatabaseException.java      Erreur contrôlée avec Reason
│   │   │   ├── DatabaseExecutor.java       Pool de threads SQL dédié, file bornée
│   │   │   ├── ConnectionProvider.java     Accès contrôlé aux connexions
│   │   │   ├── HikariConnectionProvider.java  Pool HikariCP unique + MariaDB Connector/J
│   │   │   ├── TransactionManager.java     Connexion / transaction sur un thread SQL
│   │   │   ├── MigrationManager.java       Flyway, opérations destructives désactivées
│   │   │   ├── SqlWork.java                Travail SQL sur une connexion prêtée
│   │   │   ├── DatabaseAvailability.java   DatabaseState → Availability (phase 1.4)
│   │   │   ├── OperationFailures.java      Exceptions → OperationResult (phase 1.4)
│   │   │   └── repository/                 Jdbc (requêtes préparées), RowMapper, StatementBinder,
│   │   │                                   MetadataRepository (technique)
│   │   ├── command/StealASpawnerCommand.java   /sas reload, /sas database status
│   │   └── logging/PluginLog.java
│   ├── main/resources/
│   │   ├── plugin.yml                       Commande, permissions, liste `libraries` générée
│   │   ├── config.yml, messages.yml, spawners.yml, economy.yml, collectors.yml, database.yml
│   │   └── db/migration/V1__initial_schema.sql
│   ├── test/java/…                          193 tests JUnit 6 / MockBukkit (sans base de données)
│   └── integrationTest/                     23 tests contre une vraie MariaDB (Testcontainers ou serveur externe)
└── docs/
```

## Configuration (phase 1.2)

```
Démarrage / /sas reload
   │
   ▼
ConfigManager.attempt()
   ├─ crée les fichiers absents depuis le jar (jamais d'écrasement)
   ├─ lit chaque fichier (UTF-8) → YamlConfiguration temporaire
   ▼
ConfigValidator.validate(fichiers, défauts, environnement, dossier)   ← aucune écriture
   ├─ ERROR  : type, valeur, champ obligatoire, version, cohérence
   ├─ WARNING: clé inconnue, valeur optionnelle absente (défaut utilisé)
   ▼
reload uniquement : database.yml identique à l'état actif ? sinon ERROR « redémarrage requis »
   ▼
0 erreur ? ── oui ──► publication atomique du ConfigurationSnapshot (volatile)
   non ──► démarrage : plugin désactivé proprement ; reload : ancien snapshot conservé
```

- `YamlConfiguration` sert à **lire**, jamais à écrire les fichiers utilisateur.
- `ConfigurationSnapshot` est immuable (records, `Map.copyOf`) ; lecture via `configManager().snapshot()`.
- Messages Adventure/MiniMessage ; placeholders insérés avec `Placeholder.unparsed` (jamais interprétés).

## Base de données (phase 1.3)

### Packaging des dépendances

| Bibliothèque | Version | Rôle |
|---|---|---|
| HikariCP | 7.1.0 | Pool de connexions |
| MariaDB Connector/J | 4.0.0 | Pilote JDBC (Java 17+) |
| Flyway Core | 13.13.0 | Migrations versionnées |
| Flyway MySQL (`flyway-mysql`) | 13.13.0 | Support MariaDB de Flyway (`MariaDBDatabaseType`) |

**Choix : mécanisme `libraries` de `plugin.yml` (chargeur de bibliothèques de Paper), sans shading.**

- La liste `libraries` est **générée** par `processResources` depuis `build.gradle.kts` : une seule source de vérité. Le test `PluginPackagingTest` vérifie que les versions de `plugin.yml` sont celles des jars testés.
- **Pas de relocalisation** : Flyway découvre son support MariaDB par `ServiceLoader` (`META-INF/services/org.flywaydb.core.extensibility.Plugin`) et lit ses ressources internes ; relocaliser ces paquets est une source classique de pannes. Le chargeur de Paper isole les bibliothèques dans le chargeur du plugin, sans conflit avec d'autres plugins.
- **Découverte vérifiée** : `PluginClassLoader` de Paper 1.21.11 combine dans `getResources()` les ressources du plugin et celles de son `libraryLoader` (vérifié dans le bytecode de `paper-api`). Flyway est donc configuré avec le chargeur du plugin, qui voit à la fois `db/migration` (jar du plugin) et les services Flyway (bibliothèques).
- **Pilote JDBC** : `MariaDbDataSource` est instancié directement et fourni à HikariCP ; aucun recours à `DriverManager` ni à la découverte de pilotes.
- Jar du plugin : ~110 Ko. Vérifié sur Paper 1.21.11 réel : téléchargement des 4 bibliothèques (+ `slf4j-api`), migrations, TLS.
- Inconvénient assumé : accès à Maven Central nécessaire au **premier** démarrage (cache dans `libraries/` ensuite). Documenté dans GitBook (copie du dossier `libraries/` pour les hébergeurs sans Internet).

### Flux d'une opération

```
Module (thread serveur)
  │ database.supplyAsync(conn -> repo.find(conn, …))         ← refus immédiat si état ≠ READY
  ▼
DatabaseExecutor (threads « StealASpawner-DB-n », file bornée ; saturée → OVERLOADED, jamais sur l'appelant)
  ▼
TransactionManager.withConnection / inTransaction           ← interdit sur le thread principal (MAIN_THREAD)
  ├─ connexion empruntée au pool HikariCP (try-with-resources)
  ├─ requêtes préparées (Jdbc), ResultSet mappé puis fermé dans le contexte
  └─ connexion rendue ; erreur de connexion → DatabaseManager passe DEGRADED
  ▼
CompletableFuture<T> ──thenAcceptAsync(…, database.serverThread())──► retour explicite sur le thread serveur
```

Règles : jamais de `join()`/`get()` sur le thread principal ; jamais d'API Bukkit dans un `SqlWork` ; aucune connexion conservée hors d'un `SqlWork` ; pas de pool commun `ForkJoinPool`.

### Cycle de vie

```
start() ──► DISABLED (database.enabled: false ; aucun pool)
        └─► INITIALIZING ──(thread SQL : pool, SELECT VERSION(), Flyway)──► READY ──► health check périodique
                         └─(erreur)──► FAILED (pool fermé, services bloqués jusqu'au redémarrage)
READY ⇄ DEGRADED  (échec d'un check ou d'une opération / check réussi)
shutdown() ──► SHUTTING_DOWN ──(surveillance arrêtée, opérations en cours ≤ shutdown-timeout, file annulée, pool fermé)──► STOPPED
```

- **Activation Bukkit ≠ disponibilité** : `onEnable` rend la main immédiatement, la base termine son démarrage en arrière-plan.
- **Politique d'échec au démarrage** : le plugin reste activé mais toutes les opérations sont refusées (`FAILED`), l'erreur est visible dans la console et `/sas database status`. Pas de nouvelle tentative automatique des migrations : redémarrage requis. Les futures phases de gameplay pourront rendre la base obligatoire (désactivation du plugin).
- **Délais bornés** : connexion TCP (`connectTimeout`), obtention d'une connexion (`connection-timeout-ms`), validation, lecture (`socketTimeout`), arrêt (`shutdown-timeout-seconds`, + 1 s).
- **Reprise** : vérification à intervalle fixe (pas de boucle agressive) ; HikariCP remplace les connexions mortes ; retour à `READY` uniquement après un aller-retour réussi ; journal à chaque changement d'état et rappel toutes les 10 vérifications échouées ; aucune écriture mise en attente ni rejouée.
- **Arrêt sans interblocage et borné** : aucune tâche SQL n'attend le thread principal ; la fermeture du pool est faite dans un thread dédié avec une attente de 5 s maximum, car `Connection.abort()` de MariaDB Connector/J peut attendre une lecture socket bloquée. Une connexion bloquée sur un serveur muet est libérée en arrière-plan à `socket-timeout-ms`.

### Transactions

`TransactionManager.inTransaction` : autocommit désactivé, travail sur une seule connexion, commit ou rollback ; l'exception d'origine est conservée (échecs de rollback en `suppressed`) ; un commit en échec lève `COMMIT_UNCERTAIN` **sans rejeu** ; autocommit restauré (connexion évincée sinon) ; transactions imbriquées refusées (`NESTED_TRANSACTION`) — passer la `Connection` aux repositories pour participer à la transaction courante. Isolation : défaut InnoDB (`REPEATABLE READ`).

### Migrations

- Flyway, `classpath:db/migration`, table `sas_schema_history`.
- `cleanDisabled(true)`, `baselineOnMigrate(false)`, `validateOnMigrate(true)`, aucun `ignoreMigrationPatterns` (migration modifiée, échouée, manquante ou **plus récente que le plugin** = refus), `outOfOrder(false)`, `createSchemas(false)`, pas de `repair` automatique, aucun fichier de configuration ni variable `FLYWAY_*` lus.
- **Ne jamais modifier une migration appliquée** ; toute évolution = nouvelle migration `V<n>__description.sql`.
- MariaDB valide implicitement les DDL : une migration qui échoue à mi-chemin laisse les instructions précédentes appliquées (vérifié par `MigrationIntegrationTest`). Une seule modification structurelle par migration. Procédure de récupération documentée dans GitBook (*Database Troubleshooting*).
- V1 : uniquement la table technique `sas_metadata`.

### Sécurité des identifiants

- Mot de passe : variable d'environnement prioritaire (`password-env`, obligatoire si renseignée), sinon `password`. Type `Secret` : `toString()` masqué, comparaison à temps constant, `redact()` appliqué aux messages d'erreur.
- URL JDBC sans identifiant ; utilisateur et mot de passe passés séparément au pilote.
- Compte `root` refusé ; privilèges minimaux documentés (exécution : `SELECT, INSERT, UPDATE, DELETE` ; migrations : `CREATE, ALTER, INDEX, REFERENCES`), procédure de révocation entre deux mises à jour.
- TLS `verify-full` par défaut (zéro configuration vérifié avec MariaDB 11.8).

### Configuration `database.yml` : écarts avec la proposition initiale

| Proposition | Retenu | Raison |
|---|---|---|
| — | `database.ssl-ca-file` ajouté | `verify-ca`/`verify-full` avec une autorité de certification privée (option `serverSslCert` du pilote) |
| — | `pool.socket-timeout-ms` ajouté (60000) | Borne la lecture d'une réponse MariaDB (option `socketTimeout` du pilote) ; sans elle une requête pourrait attendre indéfiniment |
| `ssl-mode` libre | `disable`, `trust`, `verify-ca`, `verify-full` | Valeurs du pilote ; `allow` (chiffrement opportuniste) exclu |
| `maximum-pool-size` ≥ 1 | ≥ 2 | Flyway et la surveillance ont besoin d'une connexion en parallèle des opérations |
| — | `executor.threads` ≤ `maximum-pool-size` | Un thread sans connexion ne ferait qu'attendre `connection-timeout-ms` |
| `idle-timeout-ms` libre | 0 ou ≥ 10000, < `max-lifetime-ms` | Contraintes HikariCP |
| `max-lifetime-ms` libre | ≥ 30000 | Minimum HikariCP |

### Futur schéma de données (non implémenté)

Conventions pour les phases suivantes : InnoDB, `utf8mb4`, préfixe `sas_`, UUID stockés en `BINARY(16)` (ou `CHAR(36)` si lisibilité requise), montants en `DECIMAL(30,4)` manipulés en `BigDecimal` (jamais `double`), horodatages UTC en `TIMESTAMP(3)`/`DATETIME(3)`, contraintes d'unicité et index explicites, une migration par évolution.

| Table | Contenu prévu | Clés et contraintes prévues |
|---|---|---|
| `sas_players` | Joueur connu du plugin | PK `uuid` ; nom, première/dernière connexion (UTC) ; index sur le nom |
| `sas_wallets` | Solde d'un joueur | PK/FK `player_uuid` ; `balance DECIMAL` avec `CHECK (balance >= 0)` ; `version` pour le verrouillage optimiste |
| `sas_transactions` | Journal des mouvements d'argent (production, vol, achat) | PK ; **`operation_id` UNIQUE** (idempotence : un crédit rejoué est rejeté) ; montant `DECIMAL`, type, joueurs source/destination, horodatage ; index par joueur et date |
| `sas_factions` | Factions | PK ; nom UNIQUE |
| `sas_faction_members` | Appartenance | PK (`faction_id`, `player_uuid`) ; `player_uuid` UNIQUE (une faction par joueur) |
| `sas_claims` | Territoires | PK ; monde + coordonnées de chunk UNIQUE ; FK faction |
| `sas_spawners` | Spawners posés | PK ; propriétaire, type, **niveau conservé lors d'un vol**, position UNIQUE, horodatage de dernière collecte (production hors ligne illimitée calculée à la demande) |
| `sas_collectors` | Collecteurs | PK ; propriétaire, position UNIQUE, contenu `DECIMAL` |
| `sas_audit_logs` | Actions sensibles (vols, commandes admin) | PK ; acteur, action, cible, détails, horodatage ; index par date |

Protection contre les doubles crédits et duplications : `operation_id` unique par opération économique, transactions InnoDB avec verrous de ligne (`SELECT … FOR UPDATE`, testé dans `concurrentTransactionsDoNotLoseUpdates`), vérifications de version, aucune relecture automatique d'un commit incertain. La production hors ligne reste **illimitée** côté gameplay ; les limites techniques (précision `DECIMAL`, débordement) seront contrôlées explicitement et produiront une erreur, jamais une corruption silencieuse.

### Tests

- **Unitaires (126)** : fournisseur JDBC factice instrumenté (`FakeConnectionProvider`, proxys `Connection`) pour les transactions, l'exécuteur et le cycle de vie ; MockBukkit pour les commandes.
- **Intégration (21)** : vraie MariaDB (Testcontainers en CI sur 11.8.10 et 10.11.20 ; serveur externe en local via `SAS_IT_MARIADB_*`). Coupures réseau simulées par un proxy TCP (`TcpProxy`). La tâche `integrationTest` échoue si aucun test n'est exécuté ou si un test est ignoré. Jamais H2.
- La cible de ~400 joueurs **n'est pas validée** : aucun test de charge représentatif à ce stade.

### API interne pour les phases suivantes

| Besoin | API |
|---|---|
| Lire la configuration | `plugin.configManager().snapshot()` |
| Envoyer un message | `plugin.messageManager().send(audience, MessageKey.X, MessageManager.placeholder("nom", valeur))` |
| Lire/écrire en base | `plugin.database().supplyAsync(conn -> …)` / `transactionAsync(conn -> …)` puis `plugin.tasks().onServerThread(future, (valeur, erreur) -> …)` (phase 1.4 ; `thenAcceptAsync(…, database.serverThread())` reste possible mais ne protège pas contre les callbacks tardifs) |
| Vérifier une disponibilité | `Availability.requireAll(...)`, puis `OperationResult.failure(OperationStatus.SERVICE_UNAVAILABLE, …)` |
| Déclarer un service avec ressources | `ServiceDefinition` enregistrée dans `StealASpawnerPlugin.declareServices` |
| Écrire un repository | Méthodes prenant une `Connection`, implémentées avec `Jdbc.query/queryOne/update` |
| Faire évoluer le schéma | Nouveau fichier `src/main/resources/db/migration/V<n>__description.sql` + tests d'intégration |

## Architecture des services (phase 1.4)

> Cette section distingue **ce qui est développé** (✅) des **conventions** à appliquer par les futures phases (📐).

### Packages et frontières ✅

```mermaid
graph TD
    root["StealASpawnerPlugin (racine de composition)"] --> command
    root --> database
    root --> config
    root --> core
    command --> database
    command --> config
    database --> config
    database --> core
    config --> logging
    core --> logging
```

| Package | Responsabilité | Peut dépendre de |
|---|---|---|
| `logging` | Journalisation, niveau de log | — |
| `core` | Fondations techniques : registre, cycle de vie, disponibilité, contextes d'exécution, conventions de résultat | `logging` |
| `config` | Fichiers YAML, validation, snapshot immuable, messages | `logging` |
| `database` | MariaDB : pool, exécuteur SQL, transactions, migrations, surveillance | `config`, `core`, `logging` |
| `command` | Commandes Bukkit : lecture des paramètres, appel des services, affichage | `config`, `core`, `database`, `logging` |
| *(racine)* | Assemblage : construit, déclare le cycle de vie, injecte | tout |

Ces règles sont vérifiées par `PackageDependencyTest` (directions autorisées, absence de cycle). Un cycle `config` ↔ `logging` hérité de la phase 1.2 a été supprimé en déplaçant `LogLevel` dans `logging`.

📐 **Futurs modules métier** (`players`, `economy`, `spawners`, `collectors`, `factions`, `claims`, `raiding`, `admin`, `audit`, `integrations`) : un package par module, ajouté lors de son développement. Un module peut dépendre de `core`, `config`, `database`, `logging` et des **interfaces publiques** d'autres modules déclarés comme dépendances de cycle de vie ; jamais de leurs implémentations ni de leurs tables. Les commandes et listeners ne contiennent ni logique métier ni SQL : ils capturent les données Bukkit, appellent un service et affichent son résultat. Aucun module n'est créé vide par anticipation.

### Registre de services ✅

`ServiceRegistry` (`core.service`) : registre **typé** (`ServiceKey<T>`) appartenant à une instance du plugin. Il détecte les doublons, distingue `require` (obligatoire) et `find` (facultatif, par exemple une intégration), est verrouillé à la fin de `onEnable` et vidé dans `onDisable`. Il n'est **pas** un Service Locator : il n'est jamais statique, jamais transmis aux classes métier, et seule la racine de composition l'utilise pour injecter les dépendances par constructeur (aujourd'hui : la commande `/sas`).

### Cycle de vie ✅

```mermaid
stateDiagram-v2
    [*] --> NEW
    NEW --> STARTING : startAll()
    STARTING --> RUNNING : start ok
    STARTING --> FAILED : exception
    RUNNING --> STOPPING : stopAll()
    FAILED --> STOPPING : nettoyage après échec
    STOPPING --> STOPPED : stop ok
    STOPPING --> FAILED : erreur ou délai dépassé
```

`ServiceLifecycleManager` (`core.lifecycle`) gère uniquement les composants qui ont des ressources à ouvrir et fermer (`ServiceDefinition` : nom, dépendances, `start`, `stop`, délai d'arrêt, disponibilité). Les objets simples (`MessageManager`, commandes) n'ont pas de cycle de vie.

| Garantie | Mise en œuvre |
|---|---|
| Ordre de démarrage | Tri topologique des dépendances ; à égalité, ordre d'enregistrement (déterministe) |
| Dépendances manquantes, cycles | Détectés avant tout démarrage (`LifecycleException`, membres du cycle nommés) |
| Échec de démarrage | Le service en échec et ceux déjà démarrés sont arrêtés en ordre inverse, puis l'exception remonte (le plugin se désactive) |
| Arrêt | Ordre inverse ; chaque `stop` s'exécute sur un thread démon, attendu au plus son délai ; une erreur ou un dépassement est journalisé et l'arrêt continue |
| Double démarrage / arrêt | `startAll` refusé une seconde fois ; `stopAll` idempotent ; le `stop` des services doit être idempotent |
| Délais | Aucun délai cumulatif artificiel : le gestionnaire attend chaque service **seulement le temps nécessaire**, le délai d'un service n'étant qu'un plafond. Le service SQL fournit sa propre borne (`DatabaseManager.shutdownBound()`), + 2 s de marge. |

Services gérés aujourd'hui :

```mermaid
graph LR
    configuration --> database
    configuration --> tasks
    database --> tasks
```

| Service | `start` | `stop` (délai) |
|---|---|---|
| `configuration` | Charge et valide les YAML (échec = plugin désactivé) | Libère le snapshot (2 s) |
| `database` | Crée le `DatabaseManager` à partir de la configuration validée et lance son démarrage asynchrone | `DatabaseManager.shutdown()` (`shutdownBound()` + 2 s) |
| `tasks` | — | Ferme le `TaskScope` (1 s) : plus aucun résultat livré pendant l'arrêt de la base |

Le service SQL **conserve son propre cycle de vie** (7 états, phase 1.3). Le gestionnaire ne fait que déclencher `start`/`shutdown` et lire sa disponibilité : aucun second système concurrent.

### Disponibilité ✅

`ServiceState` décrit le cycle de vie (démarré ou non) ; `Availability` (`AVAILABLE`, `DEGRADED`, `UNAVAILABLE` + raison) décrit la capacité à servir. Le service `database` reste `RUNNING` pendant une coupure, mais sa disponibilité devient `DEGRADED` : l'état n'est jamais dupliqué, il est **dérivé** de `DatabaseState` par `DatabaseAvailability`.

`PluginReadiness` calcule à la demande cinq niveaux : activé (Bukkit), infrastructure (tous les services `RUNNING`), base de données, services de gameplay (aucun aujourd'hui, donc indisponible), gameplay (tout disponible). Il est journalisé au démarrage.

📐 Un futur service vérifie ses dépendances avant d'accepter une opération :

```java
Availability ready = Availability.requireAll(lifecycle.availability("database"), lifecycle.availability("players"));
if (!ready.isAvailable()) {
    return OperationResult.failure(OperationStatus.SERVICE_UNAVAILABLE, ready.reason());
}
```

Base désactivée ou indisponible : refus, jamais de résultat fictif, de solde ou d'objet créé artificiellement.

### Contextes d'exécution et contrats de threading ✅

| Contexte | Mécanisme | Autorisé | Interdit |
|---|---|---|---|
| Thread serveur | `ServerThreadExecutor` (planificateur Bukkit), `TaskScope.onServerThread` | API Bukkit, capture des données (UUID, valeurs) | SQL, `join()`/`get()` sur une opération |
| Exécuteur SQL | `DatabaseService.supplyAsync` / `transactionAsync` (threads `StealASpawner-DB-n`, file bornée) | JDBC via `SqlWork` | API Bukkit, attente du thread serveur |
| Asynchrone non SQL | **Aucun pour l'instant** (pas de besoin) | — | Pool commun `ForkJoinPool` pour un travail critique ; nouveau pool par service |

Parcours type d'une future opération :

```mermaid
sequenceDiagram
    participant S as Thread serveur
    participant DB as Exécuteur SQL
    S->>S: capture UUID et paramètres (aucun objet Player conservé)
    S->>DB: database.transactionAsync(conn -> repository...)
    DB-->>DB: requêtes préparées, commit
    DB-->>S: TaskScope.onServerThread(résultat)
    S->>S: si l'instance est active : Bukkit.getPlayer(uuid), affichage
```

`TaskScope` (une instance par plugin) suit les opérations en cours sans conserver les futures terminées. Il livre les résultats sur le thread serveur **uniquement si l'instance est encore active au moment de l'exécution** : aucun ancien callback ne peut agir sur une nouvelle instance. Il journalise les exceptions des callbacks et refuse les nouvelles opérations à l'arrêt. `close()` **n'annule pas** les requêtes JDBC : les futures suivies échouent avec `ScopeClosedException` (« résultat non livré »), distinct d'un échec confirmé ou d'un résultat incertain. Les références capturées par un callback sont libérées à la fin de l'opération (au plus tard `socket-timeout-ms`).

### Résultats et erreurs ✅ (convention) 📐 (usage)

`OperationStatus` : `SUCCESS`, `INVALID_INPUT`, `NOT_FOUND`, `PERMISSION_DENIED`, `CONFLICT`, `SERVICE_UNAVAILABLE`, `BUSY` (attendus, journalisés sans stack trace), `INTERNAL_ERROR`, `OUTCOME_UNKNOWN` (techniques, journalisés sans secret). `OperationResult<T>` (scellé : `Success` / `Failure`) : jamais `null`, jamais de valeur par défaut masquant un échec. Un module peut définir un type de résultat plus précis.

`OperationFailures` (package `database`) convertit les exceptions en conservant la distinction entre « rien n'a été exécuté » et « résultat inconnu » :

| Cause | Lecture | Transaction | Écriture auto-commit |
|---|---|---|---|
| Base désactivée, indisponible, arrêt | `SERVICE_UNAVAILABLE` | `SERVICE_UNAVAILABLE` | `SERVICE_UNAVAILABLE` |
| File SQL saturée | `BUSY` | `BUSY` | `BUSY` |
| Connexion perdue | `SERVICE_UNAVAILABLE` | `SERVICE_UNAVAILABLE` (InnoDB annule une transaction non validée) | `OUTCOME_UNKNOWN` |
| Erreur SQL | `INTERNAL_ERROR` | `INTERNAL_ERROR` (rollback) | `OUTCOME_UNKNOWN` |
| Commit incertain | `OUTCOME_UNKNOWN` | `OUTCOME_UNKNOWN` | `OUTCOME_UNKNOWN` |
| Résultat non livré (arrêt) | `SERVICE_UNAVAILABLE` | `OUTCOME_UNKNOWN` | `OUTCOME_UNKNOWN` |

📐 Règle : toute écriture critique utilise `transactionAsync`.

### Événements internes — décision : non implémentés ✅

Aucun producteur ni consommateur n'existe : un bus d'événements serait une abstraction sans usage. Les futures phases utiliseront des callbacks explicites ou les événements Bukkit. 📐 Si un mécanisme est créé, il devra garantir :
- abonnements typés et désabonnement ;
- une instance par plugin ;
- un contrat de threading explicite (thread serveur) ;
- une file bornée ;
- des exceptions d'abonnés isolées et journalisées ;
- un nettoyage à l'arrêt.

Un événement métier lié à une transaction n'est publié **qu'après confirmation du commit**, et il n'est jamais une preuve de persistance.

### Caches 📐

MariaDB est la source de vérité. Un futur cache doit respecter ces règles :
- taille bornée, et expiration si pertinent ;
- structures concurrentes ;
- invalidation **après** commit confirmé uniquement ;
- nettoyage à la déconnexion du joueur ;
- comportement explicite en cas de perte de MariaDB : lecture seule ou refus, jamais d'écriture mémorisée.

Aucune opération économique n'est conservée seulement en mémoire, et pas de write-behind sans garantie de durabilité démontrée.

### Identifiants et modèles 📐

- UUID Minecraft pour les joueurs.
- Un identifiant persistant pour chaque objet métier (spawner, collecteur, faction).
- Un **identifiant d'opération unique** (UUID généré au moment de la demande) pour chaque opération économique.
- `BigDecimal` pour les montants (`DECIMAL` en base).
- Horodatages UTC (`Instant`).
- Records immuables, avec validation explicite à la construction.

Aucune classe `Player`, `Wallet`, `Spawner` ou `Faction` n'est créée dans cette phase.

### Intégrité et idempotence 📐

Obligatoire pour chaque opération critique :

1. un `operation_id` stable, créé une fois par demande et réutilisé par toute nouvelle tentative ;
2. dans **une seule transaction** : insertion de l'`operation_id` dans un journal à contrainte `UNIQUE` (`sas_transactions`), vérification, modification des données. Un doublon (`UNIQUE` violé) signifie « déjà appliquée » : on renvoie le résultat enregistré, sans double effet ;
3. jamais de rejeu automatique d'un résultat `OUTCOME_UNKNOWN` ;
4. réconciliation (future) : relire le journal par `operation_id` pour savoir si l'opération a été appliquée, puis informer le joueur.

| Opération future | Règles particulières |
|---|---|
| Collecte de l'argent d'un spawner | Production hors ligne **illimitée**, calculée depuis l'horodatage de dernière collecte. Mise à jour de cet horodatage et crédit dans la même transaction, avec un verrou de ligne (`SELECT … FOR UPDATE`) sur le spawner. |
| Transfert d'argent | Débit et crédit dans la même transaction. Ordre de verrouillage stable (par identifiant) pour éviter les interblocages. Solde jamais négatif (`CHECK`). |
| Achat d'une amélioration | Vérification du solde, débit et changement de niveau atomiques. Aucun tarif inventé : il sera défini par une phase ultérieure. |
| Vol d'un spawner | Changement de propriétaire **en conservant le niveau**, avec un verrou sur le spawner pour qu'un seul voleur réussisse. |
| Vol d'un collecteur | Transfert du collecteur et de son contenu (**100 % volable**) dans la même transaction. |

### Configuration et rechargement 📐

Les services reçoivent le `ConfigManager` (ou une vue dédiée) et lisent `snapshot()` **au moment de l'opération** : un snapshot immuable et cohérent, jamais d'objet YAML.

Un paramètre est de l'un de ces deux types :
- **rechargeable** : lu à chaque usage ;
- **structurel** : appliqué au démarrage. Un changement fait échouer le reload avec « redémarrage requis », comme pour `database.yml`.

Aucune notification de reload n'existe. Comme aucun service ne garde de copie partielle, le reload reste transactionnel. Si une notification devient nécessaire, elle ne sera envoyée qu'après publication du nouveau snapshot, et un abonné en échec ne pourra pas rendre le reload partiellement appliqué.

### Règles d'arrêt ✅

L'arrêt suit cet ordre :
1. `tasks` : plus aucun résultat n'est livré ;
2. `database` : borne de la phase 1.3 (refus des nouvelles opérations, arrêt de l'exécuteur, pool fermé en 5 s au plus, libération différée des connexions bloquées) ;
3. `configuration`.

Tous les threads sont démons. La distinction est conservée entre l'**arrêt du plugin** (borné, environ 30 s au maximum par défaut) et la **libération complète** d'une connexion bloquée (`socket-timeout-ms`). Le gestionnaire n'ajoute aucun délai : c'est vérifié par `lifecycleShutdownAddsNoDelayWhenMariaDbIsSilent`, où l'arrêt avec un MariaDB muet reste inférieur à la borne SQL.

### Conventions de développement 📐

- Injection par constructeur ; aucun singleton ni état statique mutable ; une interface seulement si elle a plusieurs implémentations ou sert de frontière de module.
- Une classe = une responsabilité ; pas de framework d'injection.
- Commandes et listeners : capture → service → affichage ; aucun SQL hors `database` et des repositories des modules.
- Toute méthode publique importante documente son contexte de thread.
- Tout nouveau service avec ressources est déclaré dans le cycle de vie, avec un `stop` borné et idempotent.
- Pas de file non bornée, pas de tâche périodique sans besoin, pas de pool de threads par service.
- Tests : comportements réels et isolés ; tests d'intégration MariaDB pour tout ce qui touche au SQL.

## Principes

1. **Classe principale mince** ✅
2. **Un module par domaine** (`config`, `database`, `command`, `logging`) ✅
3. **Logique séparée de Bukkit** (`ConfigValidator`, tout le package `database`) ✅
4. **Intégrations optionnelles isolées** (LuckPerms, Oraxen) — à venir.
5. **Performance** : aucune opération bloquante répétée sur le thread principal ✅ ; validation de charge à venir.
