# Architecture — Steal a Spawner

## État actuel (phase 1.3)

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
│   │   ├── StealASpawnerPlugin.java        Assemble les modules, aucune logique métier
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
│   │   │   └── repository/                 Jdbc (requêtes préparées), RowMapper, StatementBinder,
│   │   │                                   MetadataRepository (technique)
│   │   ├── command/StealASpawnerCommand.java   /sas reload, /sas database status
│   │   └── logging/PluginLog.java
│   ├── main/resources/
│   │   ├── plugin.yml                       Commande, permissions, liste `libraries` générée
│   │   ├── config.yml, messages.yml, spawners.yml, economy.yml, collectors.yml, database.yml
│   │   └── db/migration/V1__initial_schema.sql
│   ├── test/java/…                          126 tests JUnit 6 / MockBukkit (sans base de données)
│   └── integrationTest/                     21 tests contre une vraie MariaDB (Testcontainers ou serveur externe)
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
| Lire/écrire en base | `plugin.database().supplyAsync(conn -> …)` / `transactionAsync(conn -> …)` puis `thenAcceptAsync(…, database.serverThread())` |
| Écrire un repository | Méthodes prenant une `Connection`, implémentées avec `Jdbc.query/queryOne/update` |
| Faire évoluer le schéma | Nouveau fichier `src/main/resources/db/migration/V<n>__description.sql` + tests d'intégration |

## Principes

1. **Classe principale mince** ✅
2. **Un module par domaine** (`config`, `database`, `command`, `logging`) ✅
3. **Logique séparée de Bukkit** (`ConfigValidator`, tout le package `database`) ✅
4. **Intégrations optionnelles isolées** (LuckPerms, Oraxen) — à venir.
5. **Performance** : aucune opération bloquante répétée sur le thread principal ✅ ; validation de charge à venir.
