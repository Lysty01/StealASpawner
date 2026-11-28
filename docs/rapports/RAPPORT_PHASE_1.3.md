# Rapport de développement — Phase 1.3 : infrastructure MariaDB

| | |
|---|---|
| **Projet** | Steal a Spawner — plugin Paper 1.21.11 |
| **Phase** | 1.3 — MariaDB, HikariCP, migrations SQL et persistance |
| **Date** | 28/11/2026 |
| **Version** | `0.1.0-SNAPSHOT` (inchangée, aucune release) |
| **Branche** | `feature/phase-1.3-database` (depuis `develop`, `70bcd3e`) |
| **Pull Request** | [#5](https://github.com/Lysty01/StealASpawner/pull/5) vers `develop` — fusionnée (`e34bdc5`) |
| **Statut** | ✅ Terminée — ✅ validée et fusionnée dans `develop` via la PR #5 (commit de fusion `e34bdc5`) |

## Résumé

| Indicateur | Résultat |
|---|---|
| `./gradlew clean build` | ✅ BUILD SUCCESSFUL |
| Tests unitaires et MockBukkit | ✅ **126 réussis**, 0 échec, 0 ignoré (47 existants conservés, 79 nouveaux) |
| Tests d'intégration MariaDB réelle | ✅ **21 réussis** en local (MariaDB 11.8.10). En CI sur `7e542fb` : **19/19 sur 10.11.20 et 19/19 sur 11.8.10**, 0 ignoré (les 2 tests d'arrêt borné ajoutés ensuite sont vérifiés par la CI du dernier commit) |
| GitHub Actions | `2588bb5` ✅ et `7e542fb` ✅ (3 jobs sur 3 chacun) ; dernier commit : voir § 18 |
| `checkDocs` | ✅ 38 fichiers Markdown, 178 liens, 25 pages GitBook, 1 commande, 2 permissions |
| Tests Paper 1.21.11 réels | ✅ 10 scénarios sur 10 |
| Fuite de mot de passe (logs Paper, diagnostics, tests) | ✅ 0 occurrence |
| Fonctionnalités de gameplay / tables métier | Aucune (conforme) |
| Paper / Java / Gradle | Inchangés (1.21.11 / 21 / 9.9.2) |

---

## 1. Objectifs

Fournir aux futurs modules une infrastructure SQL professionnelle :
- configuration MariaDB ;
- pool HikariCP et pilote MariaDB ;
- migrations Flyway versionnées ;
- exécuteur asynchrone et transactions ;
- base Repository ;
- cycle de vie, surveillance et reprise ;
- commande de diagnostic ;
- tests unitaires, tests d'intégration réels et documentation.

Rien de tout cela ne développe de gameplay.

## 2. Architecture

```
com.stealaspawner
├── StealASpawnerPlugin           assemble config → database → commandes
├── config/   … (phase 1.2) + DatabaseConfiguration, DatabaseConfigValidator, Secret
├── database/
│   ├── DatabaseService           API asynchrone (supplyAsync, transactionAsync, serverThread, health)
│   ├── DatabaseManager           cycle de vie, états, surveillance, arrêt borné (implémente DatabaseService)
│   ├── DatabaseExecutor          threads SQL dédiés, file bornée
│   ├── TransactionManager        connexion / transaction, sans rejeu
│   ├── ConnectionProvider        interface ; HikariConnectionProvider (pool unique)
│   ├── MigrationManager          Flyway sécurisé
│   ├── DatabaseState, DatabaseHealth, DatabaseException, SqlWork
│   └── repository/               Jdbc, RowMapper, StatementBinder, MetadataRepository (technique)
├── command/StealASpawnerCommand  + database status
└── logging/PluginLog
```

Contraintes respectées :
- injection par constructeur partout ;
- aucun singleton global mutable ;
- aucun SQL dans les commandes : la commande lit seulement `DatabaseHealth`, en mémoire ;
- aucune dépendance circulaire ;
- aucun appel à Bukkit depuis un thread SQL : le retour sur le thread serveur passe par un `Executor` fourni par le plugin ;
- aucune connexion conservée hors d'un `SqlWork` ;
- aucun `ResultSet` exposé, puisqu'il est mappé dans `Jdbc`.

Classes de la structure indicative non créées :
- `DatabaseConfiguration` est un record unique dans `config/` ;
- il n'y a pas de repository métier.

Diagrammes et détails : [`docs/ARCHITECTURE.md`](../ARCHITECTURE.md).

## 3. Dépendances et versions

Vérifiées le 28/11/2026 sur Maven Central, Docker Hub et mariadb.org.

| Dépendance | Version | Portée | Compatibilité |
|---|---|---|---|
| HikariCP | 7.1.0 | Exécution (Paper `libraries`) | Java 11+, dépend de `slf4j-api` (fourni par Paper) |
| MariaDB Connector/J | 4.0.0 | Exécution | `Java-Version: 17` dans le manifeste ; modes TLS `disable`, `trust`, `verify-ca`, `verify-full`, `allow` |
| Flyway Core | 13.13.0 | Exécution | Dépendances toutes optionnelles |
| Flyway MySQL | 13.13.0 | Exécution | Contient `MariaDBDatabaseType` (support MariaDB) |
| Testcontainers (`testcontainers`, `testcontainers-mariadb`, `testcontainers-junit-jupiter`) | 2.0.5 | Tests d'intégration | Package `org.testcontainers.mariadb` |
| Images MariaDB | `mariadb:11.8.10`, `mariadb:10.11.20` | CI | LTS (EOL 2028) |
| MariaDB portable Windows | 11.8.10 (SHA-256 vérifié) | Tests locaux | — |

Les dépendances existantes (Paper API, JUnit 6.1.3, MockBukkit 4.116.3) n'ont pas été modifiées.

## 4. Stratégie de packaging

**Mécanisme `libraries` de `plugin.yml`**, soit le chargeur de bibliothèques natif de Paper, sans shading. La justification complète est dans ARCHITECTURE.md.

| Point | Vérification |
|---|---|
| Une seule source de vérité | La liste `libraries` est générée par `processResources` depuis `build.gradle.kts`. `PluginPackagingTest` compare les versions de `plugin.yml` à celles des jars testés. |
| ServiceLoader (support MariaDB de Flyway) | Bytecode de `PluginClassLoader` (paper-api 1.21.11) : `getResources()` agrège les ressources du plugin et celles du `libraryLoader`. Test `flywayMariaDbSupportIsDiscoverableThroughServiceLoader`. Confirmé sur serveur réel : Flyway détecte « MariaDB 11.8 ». |
| Pilote JDBC | `MariaDbDataSource` instancié directement, sans `DriverManager` ni découverte de pilote |
| Ressources de migration | `db/migration` lu par le chargeur du plugin, passé à Flyway ; V1 appliquée sur serveur réel |
| Relocalisation | Aucune (évite de casser ServiceLoader et les ressources internes de Flyway) |
| JAR final | ~110 Ko. Paper télécharge HikariCP, MariaDB Connector/J, flyway-core, flyway-mysql et slf4j-api dans `libraries/` |
| Contrainte | Accès à Maven Central au premier démarrage, documenté dans GitBook |

## 5. Fichiers créés

| Fichier | Rôle |
|---|---|
| `src/main/java/com/stealaspawner/config/DatabaseConfiguration.java` | Record validé de `database.yml`, URL JDBC sans identifiant, détection des changements |
| `src/main/java/com/stealaspawner/config/DatabaseConfigValidator.java` | Validation de `database.yml` |
| `src/main/java/com/stealaspawner/config/Secret.java` | Valeur sensible masquée |
| `src/main/java/com/stealaspawner/database/*.java` (11 fichiers) | Infrastructure SQL |
| `src/main/java/com/stealaspawner/database/repository/*.java` (4 fichiers) | Base Repository |
| `src/main/resources/database.yml` | 6ᵉ fichier de configuration |
| `src/main/resources/db/migration/V1__initial_schema.sql` | Table `sas_metadata` |
| `src/test/java/…/config/DatabaseConfigTest.java` | 22 tests |
| `src/test/java/…/database/TransactionManagerTest.java`, `DatabaseExecutorTest.java`, `DatabaseManagerTest.java`, `MigrationManagerTest.java` | 12 + 6 + 16 + 3 tests |
| `src/test/java/…/command/DatabaseStatusCommandTest.java` | 11 tests |
| `src/test/java/…/PluginPackagingTest.java` | 3 tests |
| `src/test/java/…/testutil/FakeConnectionProvider.java`, `TestDatabaseConfigs.java` | Outils de test |
| `src/integrationTest/java/…/database/DatabaseIntegrationTest.java`, `MigrationIntegrationTest.java` | 12 + 7 tests |
| `src/integrationTest/java/…/database/it/MariaDbTestServer.java`, `TcpProxy.java` | MariaDB réelle, simulation de coupure |
| `src/integrationTest/resources/db/it-*/` | Migrations de test (jamais embarquées) |
| `src/integrationTest/README.md` | Mode d'emploi des tests d'intégration |
| `gitbook/administration/database-setup.md`, `mariadb-installation.md`, `database-configuration.md`, `database-security.md`, `database-status.md`, `database-troubleshooting.md` | Documentation administrateur |
| `gitbook/commands/sas-database-status.md` | Fiche de commande |
| `docs/rapports/RAPPORT_PHASE_1.3.md` | Ce rapport |

## 6. Fichiers modifiés

| Fichier | Modification |
|---|---|
| `build.gradle.kts` | Versions des bibliothèques, `compileOnly` + `testImplementation`, génération de `libraries`, source set et tâche `integrationTest` (échec si aucun test exécuté ou si un test est ignoré) |
| `plugin.yml` | `libraries`, usage de la commande, permission `stealaspawner.admin.database.status` |
| `StealASpawnerPlugin.java` | Démarrage et arrêt de la base, exécuteur de retour sur le thread serveur, accès `database()` |
| `StealASpawnerCommand.java` | `database status`, usage selon les permissions, complétion |
| `ConfigFile`, `ConfigValidator`, `ConfigManager`, `ConfigurationSnapshot`, `MessageKey` | Intégration de `database.yml`, environnement, refus d'un reload qui change `database.yml` |
| `messages.yml` | Placeholder `<usage>`, messages `database.status.*` |
| `ConfigManagerTest`, `StealASpawnerCommandTest`, `MessageManagerTest` | **Assertions adaptées, aucun test supprimé** : « 6 files », usage listant les sous-commandes, constructeur du snapshot |
| `.github/workflows/build.yml` | Job `integration` (matrice MariaDB). Le job `build` et la protection `chmod +x ./gradlew` sont conservés. |
| `gitbook-docs.yaml` | `language: en` |
| 12 pages GitBook | Sommaire, commandes, permissions, administration, configuration, messages, dépannage, installation, état des fonctionnalités, changelog, accueil, `/sas reload` |
| `README.md`, `CHANGELOG.md`, `docs/ROADMAP.md`, `docs/ARCHITECTURE.md`, `docs/DEVELOPMENT_LOG.md`, `docs/DOCUMENTATION.md`, `docs/rapports/RAPPORT_PHASE_1.2.md` | Documentation, statut de la phase 1.2 |

## 7. Configuration SQL

| Section | Paramètres |
|---|---|
| `database` | `enabled` (défaut `false`), `host`, `port`, `name`, `username`, `password`, `password-env` (défaut `SAS_DB_PASSWORD`), `ssl-mode` (défaut `verify-full`), `ssl-ca-file` |
| `pool` | `maximum-pool-size` 10 (2-100), `minimum-idle` 2, `connection-timeout-ms` 5000 (250-60000), `validation-timeout-ms` 3000 (< connexion), `idle-timeout-ms` 600000 (0 ou ≥ 10000, < durée de vie), `max-lifetime-ms` 1800000 (≥ 30000), `socket-timeout-ms` 60000 |
| `executor` | `threads` 4 (≤ taille du pool), `queue-capacity` 1024, `shutdown-timeout-seconds` 15 (1-60) |
| `health-check` | `interval-seconds` 30 (5-3600) |

**Base désactivée** : aucun pool n'est créé et toutes les opérations sont refusées (`DISABLED`). Aucune base n'est simulée.

**Écarts avec la proposition** (justifiés dans ARCHITECTURE.md) :
- ajout de `ssl-ca-file` et de `socket-timeout-ms` ;
- `allow` exclu des modes TLS ;
- taille de pool d'au moins 2 ;
- `threads` limité à la taille du pool ;
- contraintes HikariCP sur les délais.

## 8. Gestion des connexions

- Un seul pool HikariCP pour tout le plugin, jamais une connexion par joueur ni un pool par requête.
- Connexions empruntées puis rendues avec `try-with-resources`, y compris pour les statements et les résultats.
- `initializationFailTimeout` égal à `connection-timeout-ms` : un démarrage impossible échoue en quelques secondes (5 s mesurées sur serveur réel).
- Délais bornés : connexion TCP, obtention d'une connexion, validation, lecture.
- Diagnostic sans secret : connexions actives, inactives, ouvertes, maximum, threads en attente.
- Une connexion qui ne peut pas être réinitialisée est évincée du pool.

## 9. Gestion des threads

| Élément | Implémentation |
|---|---|
| Opérations SQL | `DatabaseExecutor` : `ThreadPoolExecutor` à taille fixe, threads démons nommés `StealASpawner-DB-n`, `ArrayBlockingQueue` bornée |
| Saturation | `AbortPolicy` transformée en future en échec `OVERLOADED`. **Jamais** de `CallerRunsPolicy`. Testé (`fullQueueRefusesWorkImmediatelyWithoutRunningItOnTheCaller`, et confirmé involontairement en intégration). |
| Exceptions | Toujours transmises par le `CompletableFuture`, jamais remontées au pool |
| Pool commun `ForkJoinPool` | Jamais utilisé pour JDBC |
| Thread principal | Les appels bloquants de `TransactionManager` y sont interdits (`MAIN_THREAD`). Aucun `join()`/`get()` dans le plugin. Retour sur le thread serveur via `serverThread()`. |
| Initialisation | Pool, version et migrations exécutés sur un thread SQL ; `onEnable` rend la main immédiatement |
| Surveillance | Thread démon `StealASpawner-DB-Health`, délai fixe entre deux vérifications |
| Arrêt | Borné de bout en bout : surveillance (`connection-timeout-ms` + 1 s), opérations (`shutdown-timeout-seconds` + 1 s), fermeture du pool (5 s maximum, dans un thread dédié). Soit environ 30 s au maximum avec les valeurs par défaut. Mesuré sur MariaDB réelle : **2,0 s** avec une requête bloquée (`SELECT SLEEP(600)`), **7,0 s** avec un MariaDB muet (contre 29,5 s avant correction). Testé aussi pendant l'initialisation et avec un pool impossible à fermer |

## 10. Migrations

- Flyway 13.13.0 avec la table `sas_schema_history` et l'emplacement `classpath:db/migration`.
- **V1** : table technique `sas_metadata` uniquement, avec une ligne `schema.created-by`.
- Sécurité :
  - `cleanDisabled(true)` ;
  - `baselineOnMigrate(false)` ;
  - `validateOnMigrate(true)` ;
  - `ignoreMigrationPatterns` vide (une migration future, échouée, modifiée ou manquante est refusée) ;
  - `outOfOrder(false)`, `createSchemas(false)` ;
  - aucun `repair` automatique, et aucune configuration externe lue.
- Commits implicites des DDL MariaDB : vérifiés par un test (la table créée avant l'erreur subsiste).
- La procédure de récupération est documentée dans GitBook (*Database Troubleshooting*).

## 11. Transactions

| Exigence | Implémentation et test |
|---|---|
| Une connexion, autocommit désactivé | `successfulTransactionIsCommittedOnOneConnectionAndReturned` |
| Commit si succès | Idem ; intégration `transactionIsCommittedAsAWhole` |
| Rollback si erreur | `sqlErrorRollsBackAndKeepsTheOriginalException`, intégration `failingTransactionIsRolledBackCompletely` |
| Exception initiale conservée | Cause d'origine conservée ; un échec du rollback est ajouté en `suppressed` (`rollbackFailureIsAttachedWithoutHidingTheOriginalError`) |
| Connexion restaurée et rendue | `connectionThatCannotBeResetIsEvicted`, compteur de connexions ouvertes à 0 dans chaque test |
| Commit incertain non rejoué | `COMMIT_UNCERTAIN`, travail exécuté une seule fois (`failedCommitIsReportedAsUncertainAndNeverRetried`) |
| Transactions imbriquées | Refusées (`NESTED_TRANSACTION`) ; la transaction externe est annulée |
| Écritures concurrentes | 200 transactions en parallèle (unitaire) ; 50 incréments concurrents avec `SELECT … FOR UPDATE` sur MariaDB réelle, résultat exact 50 |

## 12. Sécurité

| Exigence | Implémentation |
|---|---|
| Aucun secret sur GitHub | Valeurs par défaut vides. Les mots de passe de test sont aléatoires, générés à l'exécution et stockés hors dépôt. |
| Variable d'environnement | `password-env` (défaut `SAS_DB_PASSWORD`), **prioritaire** sur le fichier |
| Variable configurée mais absente | **Erreur** : aucun repli silencieux sur `password` |
| Masquage | Type `Secret` (`toString` = `******`, `redact`). Le diagnostic d'un mot de passe de mauvais type affiche `******`. L'URL JDBC ne contient aucun identifiant. Les erreurs du pilote sont filtrées. `/sas database status` n'affiche aucun secret. |
| Vérification | Tests `secretsNeverAppearInDiagnosticsSnapshotsOrLogs`, `connectionFailureAtStartupFailsWithoutLeakingThePassword`, `wrongPasswordFailsWithoutLeakingIt` ; recherche dans les logs Paper réels : 0 occurrence |
| Compte `root` | Refusé par la validation |
| Requêtes préparées | `Jdbc` et `StatementBinder` uniquement ; valeur hostile stockée littéralement, testé sur MariaDB réelle |
| Compte dédié | Privilèges minimaux documentés, et révocation des droits de migration entre deux mises à jour |
| TLS | `verify-full` par défaut, validé sur serveur réel (MariaDB 11.8, sans fichier de certificat). Avertissement si `trust`/`disable` est utilisé avec un hôte distant. |

## 13. Reconnexion

- Vérification asynchrone toutes les `interval-seconds` : validation de connexion bornée par `validation-timeout-ms`.
- Passage de `READY` à `DEGRADED` dès qu'une vérification ou une opération échoue sur une erreur de connexion (SQLState `08`, `SQL*ConnectionException`).
- Un seul avertissement au moment de la perte, puis un rappel toutes les 10 vérifications échouées.
- Opérations refusées immédiatement en `DEGRADED` : rien n'est mis en mémoire, rien n'est rejoué.
- HikariCP renouvelle les connexions. Le retour en `READY` n'a lieu qu'après un aller-retour réussi.
- Intervalle fixe, sans boucle agressive.
- Testé en unitaire, en intégration (proxy TCP) et sur serveur réel : perte détectée environ 5 s après l'arrêt de MariaDB, retour en `READY` environ 5 s après son redémarrage.

## 14. Commandes et permissions

| Commande | Permission | Défaut | Console |
|---|---|---|---|
| `/sas database status` (`/stealaspawner database status`) | `stealaspawner.admin.database.status` | `op` | ✅ |
| `/sas reload` (existante) | `stealaspawner.admin.reload` | `op` | ✅ |

La commande de statut affiche :
- l'état et la disponibilité ;
- la version de MariaDB et l'état des migrations ;
- les connexions actives, inactives et ouvertes, ainsi que le maximum ;
- les tâches en attente sur la capacité de la file ;
- la dernière vérification (heure UTC, ancienneté, résultat) et la latence ;
- la dernière erreur, quand la base est indisponible.

Aucune commande SQL arbitraire, de suppression ou de réinitialisation n'existe.

## 15. Tests unitaires

**125 réussis, 0 échec, 0 ignoré.**

| Classe | Tests | Couverture |
|---|---|---|
| Phase 1.1-1.2 (`StealASpawnerPluginTest`, `StealASpawnerCommandTest`, `ConfigManagerTest`, `MessageManagerTest`) | 47 | Conservés |
| `StealASpawnerPluginTest` (ajouts phase 1.3) | +2 | `serverThread()` exécute les tâches sur le thread principal, jamais sur le thread appelant ; tâches ignorées après désactivation (base `STOPPED`) |
| `DatabaseConfigTest` | 24 | Chemin de CA avec `&` refusé, chemin avec espaces transmis intact au pilote et URL sans identifiant (vérifié par le parseur de MariaDB Connector/J), Création de `database.yml`, configuration valide, port, taille de pool, threads, délais, TLS (valeur invalide, avertissement, CA absente), identifiants manquants, `root`, hôte et nom invalides, variable d'environnement (priorité, absente), masquage des secrets, base désactivée, changement SQL au reload (refus complet, activation) |
| `TransactionManagerTest` | 12 | Commit, rollback, exception initiale, échec de rollback, commit incertain sans rejeu, éviction, imbriquées, thread principal, connexion indisponible, concurrence, classification |
| `DatabaseExecutorTest` | 6 | Thread dédié nommé, exceptions, saturation (refus immédiat, jamais sur l'appelant), arrêt borné, annulation de la file, refus après l'arrêt |
| `DatabaseManagerTest` | 18 | Désactivée, initialisation réussie, refus avant `READY`, initialisation hors thread appelant, opérations sur threads SQL, échec de connexion sans fuite, échec de migration, `DEGRADED`/`READY`, connexion invalide, anti-spam, erreur pendant une opération, absence de fuite, arrêt (refus, idempotence, attente bornée, pendant l'initialisation), arrêt du thread de surveillance et de tous les threads SQL, arrêt borné même si le pool ne peut pas être fermé |
| `MigrationManagerTest` | 3 | Options de sécurité Flyway, table et emplacement, V1 sans opération destructive |
| `DatabaseStatusCommandTest` | 11 | Permission accordée, refusée, console, base désactivée, indisponible, dégradée, diagnostics complets, syntaxe, usage selon les permissions, complétion, aucune exécution de SQL |
| `PluginPackagingTest` | 3 | Bibliothèques de `plugin.yml` égales aux versions testées, ServiceLoader, ressources embarquées |

## 16. Tests d'intégration

**21 réussis, 0 échec, 0 ignoré** en local contre **MariaDB 11.8.10 réelle** (serveur portable officiel, mode externe) ; en CI (Testcontainers) sur **MariaDB 10.11.20 et 11.8.10** (voir § 18 pour le résultat par commit). Aucune base H2.

| Classe | Tests |
|---|---|
| `DatabaseIntegrationTest` (14) | Démarrage complet (connexion, migration, `READY`), requêtes préparées avec valeur hostile, commit, rollback complet, 50 écritures concurrentes sans perte, persistance après redémarrage sans réexécution des migrations, mauvais mot de passe sans fuite, serveur injoignable en moins de 15 s, perte et reprise de connexion (proxy TCP), restitution des connexions (200 opérations), arrêt laissant finir une requête en cours, TLS négocié selon la version, **arrêt borné avec une requête bloquée (2,0 s) et avec un MariaDB muet (7,0 s)** grâce au mode « trou noir » du proxy TCP |
| `MigrationIntegrationTest` (7) | Première installation puis second démarrage, migration modifiée (checksum), migration échouée avec commit implicite et sans réparation automatique, migration plus récente que le plugin refusée, schéma inconnu non adopté, `clean` impossible, vrai pool HikariCP |

Protection anti-faux positif : la tâche `integrationTest` échoue si 0 test est exécuté ou si au moins un test est ignoré.

## 17. Tests Paper réels

Paper 1.21.11 build 132, Java 21, JAR final de la branche, MariaDB 11.8.10 locale (port 3307).

| # | Scénario | Résultat observé |
|---|---|---|
| 1 | MariaDB désactivée | 4 bibliothèques chargées, `database.yml` créé, `Database disabled…`, statut `DISABLED`, arrêt propre ✅ |
| 2 | Activée et disponible (TLS `verify-full`) | `Database ready: MariaDB 11.8.10-MariaDB, schema version 1 (1 migration(s) applied now)`, statut `READY` ✅ |
| 3 | Activée mais inaccessible (port 3399) | `FAILED` en 5 s, `Connection refused`, services bloqués ✅ |
| 4 | Identifiants incorrects | `FAILED`, `Access denied … (using password: YES)`, mot de passe absent de tous les logs ✅ |
| 5 | Migrations réussies | V1 appliquée, `sas_schema_history` créée ✅ |
| 6 | Redémarrage du serveur | `0 migration(s) applied now` ✅ |
| 7 | Interruption de MariaDB (processus tué) | `Database connection lost…`, statut `DEGRADED` ✅ |
| 8 | Rétablissement de MariaDB | `Database connection restored after 1 failed check(s)`, `READY` ✅ |
| 9 | `/sas database status` | Diagnostics corrects dans les états `DISABLED`, `READY`, `DEGRADED` et `FAILED` ✅ |
| 10 | Arrêt propre | `StealASpawner-Pool - Shutdown completed`, `Database connections closed.` ✅ |
| — | `/sas reload` | Inchangé : succès. `maximum-pool-size` modifié : rejet avec la valeur active conservée ✅ |
| — | Packaging et classes | Aucune `ClassNotFoundException` ni `NoClassDefFoundError` ; Flyway détecte MariaDB ✅ |

Non testé sur serveur réel : les permissions côté joueur (aucun client Minecraft), couvertes par MockBukkit. L'exécution des requêtes de gameplay sera testée quand ces requêtes existeront.

## 18. Résultats CI

Résultats **par commit**. Un commit plus récent remplace le précédent sur la PR ; chaque ligne indique le commit exact vérifié.

| Commit | Contenu | Build (compilation, unitaires, MockBukkit, `checkDocs`, JAR) | Intégration MariaDB 11.8.10 | Intégration MariaDB 10.11.20 | Statut |
|---|---|---|---|---|---|
| `f22cfc8` | Premier push de la phase | — | — | — | Annulé (remplacé par le push suivant, `cancel-in-progress`) |
| `ff69866` | + rapport | ✅ | ✅ 19/19 | ❌ `initializationError` : contrôle Testcontainers refusé par TLS (§ 19 n° 10), aucun test exécuté | ❌ Échec |
| `2588bb5` | Correctif TLS du contrôle Testcontainers | ✅ (120 tests) | ✅ 19/19, 0 ignoré | ✅ 19/19, 0 ignoré | ✅ Succès |
| `7e542fb` | Revue : chemin CA avec `&`, attente du thread de surveillance | ✅ (125 tests) | ✅ 19/19, 0 ignoré | ✅ 19/19, 0 ignoré | ✅ Succès |
| *(arrêt borné)* | Arrêt borné même si MariaDB est muet (§ 19 n° 12) : +1 test unitaire, +2 tests d'intégration | Vérifié en local : ✅ 126 tests | Vérifié en local : ✅ 21/21 (MariaDB 11.8.10 portable) | CI uniquement (pas de Docker en local) | Voir la PR #5 et le message de fin de phase |

Correction automatique de la CI : **1 tentative sur 3** utilisée (`2588bb5`). Testcontainers et MariaDB 10.11 ne sont exécutés qu'en CI.

## 19. Problèmes rencontrés

| # | Problème | Solution |
|---|---|---|
| 1 | Ni Docker ni MariaDB sur le poste | MariaDB 11.8.10 portable officielle (checksum vérifié) en mode serveur externe ; Testcontainers en CI |
| 2 | Dossier temporaire vidé : serveur Paper de test absent | Paper 1.21.11 build 132 re-téléchargé (checksum vérifié) |
| 3 | Doute sur ServiceLoader avec le chargeur de Paper | Bytecode de `PluginClassLoader` inspecté, puis vérification sur serveur réel |
| 4 | `ignoreMigrationPatterns()` ambigu (surcharges varargs) | `new String[0]` |
| 5 | Détail des erreurs Flyway perdu (message sur plusieurs lignes) | Message résumé sur une ligne, sans les liens publicitaires de Flyway |
| 6 | Test d'intégration saturant la file (300 opérations pour 256 places) | Comportement correct (`OVERLOADED`) ; test ramené sous la capacité |
| 7 | Avertissement MariaDB : nom de contrainte de clé primaire ignoré | V1 simplifiée. Elle n'avait jamais été appliquée en dehors des bases de test, qui ont été recréées. |
| 8 | Latence « unknown » juste après le démarrage, et « 0 ms » | Mesure dès la requête de version ; affichage « < 1 ms » |
| 9 | GitBook avait passé la langue de l'espace en `fr` | Remise en `en` (valeur du schéma officiel). **Conflit possible** : si la langue est rechangée dans l'interface GitBook, GitBook réécrira le fichier. |
| 10 | **CI, job MariaDB 10.11.20 en échec** (1ʳᵉ tentative de correction automatique) : `Trying to connect with ssl, but ssl not enabled in the server`. MariaDB Connector/J 4 exige TLS par défaut ; MariaDB 10.11 n'a pas TLS configuré d'origine. Le contrôle de démarrage de Testcontainers échouait avant les tests (`initializationError`). Le job 11.8.10 et le build étaient verts. | `withUrlParam("sslMode", "disable")` sur le conteneur de test uniquement (les tests choisissent leur propre mode TLS). Comportement du plugin inchangé et voulu (`verify-full` refuse un serveur sans TLS), désormais documenté dans GitBook (*Database Configuration*, *Database Troubleshooting*). |
| 11 | Revue : un chemin `ssl-ca-file` contenant `&` était tronqué silencieusement par le pilote (`/srv/a&b/ca.pem` devenait `/srv/a`). | Refusé par la validation ; chemins avec espaces vérifiés avec le parseur du pilote (`7e542fb`). |
| 12 | **Arrêt non borné quand MariaDB cesse de répondre en silence** : 29,5 s mesurées, soit `socket-timeout-ms`, qui peut aller jusqu'à 1 h. Le dump de threads montre que `Connection.abort()` (MariaDB Connector/J), appelé par `HikariDataSource.close()`, attend le verrou tenu par le thread SQL bloqué en lecture. L'interruption ne débloque pas une lecture socket. | Fermeture du pool dans un thread démon dédié, attente limitée à 5 s, avertissement journalisé. La connexion bloquée est libérée en arrière-plan au plus tard à `socket-timeout-ms`. Arrêt mesuré : 7,0 s. Tests : unitaire (pool impossible à fermer) et intégration (requête bloquée, MariaDB muet). |

## 19 bis. Revue ciblée (points d'attention du responsable)

| Point | Vérification | Résultat |
|---|---|---|
| Tests MariaDB 10.11 et 11.8 | CI Testcontainers, 19 tests chacun | ✅ 19/19 et 19/19, 0 ignoré |
| Chargement de Flyway sur Paper 1.21.11 | Bytecode `PluginClassLoader`, test ServiceLoader, serveur réel (« MariaDB 11.8 » détecté, V1 appliquée) | ✅ |
| Transactions et rollbacks | 12 tests unitaires + 4 tests sur MariaDB réelle (commit, rollback complet, 50 écritures concurrentes, valeur hostile) | ✅ |
| Perte de connexion et reconnexion | Unitaires, proxy TCP en intégration, arrêt réel de MariaDB sur Paper | ✅ |
| Aucun SQL bloquant sur le thread principal | Appels bloquants refusés (`MAIN_THREAD`) ; init, opérations et surveillance sur threads dédiés ; `/sas database status` sans SQL ; **nouveau** test : `serverThread()` planifie sur le thread principal sans exécuter sur l'appelant | ✅ |
| Fermeture des connexions et exécuteurs | Compteur de connexions ouvertes à 0, pool réel `active = 0` ; **corrigé** : l'arrêt attend désormais la fin du thread de surveillance (borné) ; **nouveau** test : plus aucun thread `StealASpawner-DB*` vivant après l'arrêt ; **corrigé** : la fermeture du pool est bornée à 5 s même quand MariaDB ne répond plus (§ 19 n° 12) | ✅ |
| Protection des identifiants | Masquage, URL sans identifiant **vérifiée par le parseur du pilote** ; **corrigé** : un chemin de CA contenant `&` était tronqué silencieusement par le pilote (`/srv/a&b/ca.pem` → `/srv/a`), il est désormais refusé par la validation | ✅ |

## 19 ter. Vérifications avant validation définitive

| Demande | Vérification | Résultat |
|---|---|---|
| CI complète de `7e542fb` | GitHub Actions run 46155639125 | ✅ build, 11.8.10 (19/19), 10.11.20 (19/19), 0 ignoré |
| TLS désactivé pour le contrôle Testcontainers sans effet en production | `sslMode=disable` n'apparaît que dans `src/integrationTest` (conteneur et connexion admin de test). L'URL de production est construite uniquement depuis `ssl-mode` validé (`verify-full` par défaut, `allow` refusé). Le JAR ne contient **aucune** classe ni migration de test (0 occurrence). Le `database.yml` embarqué est en `verify-full`. | ✅ Aucun impact sur la production |
| Arrêt borné, MariaDB injoignable ou SQL bloqué | Tests d'intégration réels : requête bloquée **2,0 s**, MariaDB muet **7,0 s** (défaut corrigé, § 19 n° 12) ; test unitaire avec pool impossible à fermer (5,0 s) ; arrêt pendant l'initialisation (1,0 s) ; scénario Paper réel rejoué | ✅ Borné (environ 30 s au maximum avec les valeurs par défaut) |
| Rapport distinguant les commits | § 18 : un résultat par commit | ✅ |
| Conflits avec `develop` | `develop` = `70bcd3e`, qui est aussi la base de la branche ; `git merge-tree` sans conflit | ✅ Aucun conflit |
| Thread de fermeture et arrêt de la JVM | Code : threads `StealASpawner-DB-n`, `-Health` et `-Close` créés en démon ; threads HikariCP démons (fabrique `UtilityElf$DefaultThreadFactory` appelée avec `true`). Vérification réelle : juste après l'arrêt (7,0 s) il reste `StealASpawner-DB-2 [daemon]` et `StealASpawner-DB-Close [daemon]` | ✅ Ne peuvent pas empêcher l'arrêt de la JVM |
| Libération finale des ressources | Vérification réelle : environ 30 s après le début de la lecture bloquée (= `socket-timeout-ms` de test), plus aucun thread de l'ancienne instance ; après l'arrêt suivant, plus aucun thread `StealASpawner`/Hikari/MariaDB | ✅ Libérées au plus tard à `socket-timeout-ms` |
| Opérations interrompues jamais signalées comme réussies | Opération bloquée : `FAILED`, `CONNECTION_FAILED` (« Socket timout error ») ; file annulée en `SHUTTING_DOWN` ; commit interrompu en `COMMIT_UNCERTAIN` (test unitaire) ; une future n'est complétée avec succès que si le travail a réellement retourné un résultat | ✅ |
| Anciens threads et nouvelle instance | Aucun état statique partagé (seul `ThreadLocal` de transaction, propre au chargeur de classes et vidé en `finally`) ; MBeans HikariCP non enregistrés (pas de collision de nom) ; tâches serveur ignorées après désactivation (test) ; ancienne instance en `STOPPED` (ses threads tardifs ne journalisent rien et n'accèdent qu'à leurs propres objets). Vérification réelle : seconde instance `READY` sur la même base **pendant** la libération de la première, écriture/lecture OK, aucun avertissement | ✅ Aucune interaction |
| Délai d'arrêt et délai de libération | Distinction documentée dans GitBook (*Database Status*) : arrêt du plugin environ 30 s au maximum par défaut ; libération complète d'une connexion bloquée à `socket-timeout-ms` (60 s par défaut) | ✅ |

## 20. Limites connues

- **400 joueurs non validés** : aucun test de charge représentatif. Les tailles par défaut sont un point de départ.
- **Premier démarrage** : Paper doit atteindre Maven Central pour télécharger les bibliothèques.
- **Échec au démarrage** : état `FAILED` jusqu'au redémarrage, sans nouvelle tentative automatique (choix documenté).
- **Un seul compte** pour les migrations et l'exécution. La séparation passe par une procédure GRANT/REVOKE documentée ; elle n'est pas encore configurable.
- **Arrêt avec un MariaDB muet** : le serveur s'arrête en temps borné, mais une connexion bloquée n'est libérée qu'en arrière-plan, à l'expiration de `socket-timeout-ms` (thread démon). Un avertissement est journalisé.
- **Instruction déjà transmise** à un MariaDB devenu muet : le plugin la signale en échec et ne la rejoue jamais, mais son effet côté serveur n'est pas connu (elle a pu être exécutée, ou continuer jusqu'à ce que MariaDB détecte la déconnexion). Les futures opérations économiques devront utiliser des identifiants d'opération idempotents (voir ARCHITECTURE.md).
- **Pendant une coupure**, la détection prend jusqu'à un intervalle de vérification plus `connection-timeout-ms`. Les opérations lancées entre-temps échouent avec `CONNECTION_FAILED`.
- **Reload** : tout changement de `database.yml` impose un redémarrage.
- HikariCP écrit ses propres avertissements (« Failed to validate connection ») pendant une coupure.
- Les permissions côté joueur ont été testées par MockBukkit seulement.

## 21. Commits

| Hash | Message |
|---|---|
| `f70f730` | `chore: update phase 1.2 validation status` |
| `b869f21` | `docs(gitbook): restore English as the wiki space language` |
| `f9ac394` | `feat(database): add MariaDB persistence infrastructure and database status command` |
| `efdeb5e` | `test(database): add MariaDB integration tests` |
| `33dd0f8` | `ci: run MariaDB integration tests on MariaDB 11.8.10 and 10.11.20` |
| `f22cfc8` | `docs: document phase 1.3 architecture, packaging, changelog and development log` |
| `ff69866` | `docs: add phase 1.3 development report` |
| `2588bb5` | `fix(ci): disable TLS for the Testcontainers readiness check on MariaDB 10.11` |
| `7e542fb` | `fix(database): reject CA paths the driver cannot parse and wait for the health monitor on shutdown` |
| *(arrêt borné)* | `fix(database): bound pool shutdown when MariaDB stops answering` |

Le build (120 tests, `checkDocs`) a été vérifié à l'état du commit `f9ac394`.

## 22. Pull Request

[#5 — feat: Phase 1.3 - MariaDB persistence infrastructure](https://github.com/Lysty01/StealASpawner/pull/5) : `feature/phase-1.3-database` → `develop`. **Fusionnée** le 28/11/2026 (`e34bdc5`) après validation du responsable du projet ; CI du dernier commit `3d2a5a7` : 3 jobs sur 3 réussis.

## 23. Éléments restant à valider

1. **Relire et valider** la PR #5 : CI verte sur `2588bb5` et `7e542fb` ; résultat du dernier commit (arrêt borné) dans la PR.
2. **Politique d'échec au démarrage** : le plugin reste actif avec la base `FAILED`. À confirmer, ou à remplacer par une désactivation du plugin dans une phase de gameplay.
3. **Choix de packaging** (`libraries` de Paper) et contrainte Internet au premier démarrage.
4. **Langue GitBook** : vérifier qu'elle reste `en` après la synchronisation.
5. **Tests de charge** pour la cible de 400 joueurs, dans une phase dédiée.
6. **Test avec un client** pour les permissions côté joueur, si un serveur de test est disponible.
7. Instructions de la **phase 1.4**.

---

## Vérification de la documentation (règle permanente)

| Question | Réponse |
|---|---|
| Installation MariaDB, base et compte dédié | ✅ MariaDB Installation |
| `database.yml`, variables d'environnement, TLS, HikariCP | ✅ Database Configuration, Database Security |
| États de disponibilité, redémarrage nécessaire | ✅ Database Status, Database Configuration |
| Permissions et commandes | ✅ Permissions & Ranks, `/sas database status` |
| Migrations, sauvegardes et restauration, erreurs fréquentes | ✅ Database Troubleshooting, Database Security |
| Sommaire et `gitbook-docs.yaml` | ✅ Sommaire mis à jour (25 pages) ; `gitbook-docs.yaml` en anglais |
| Fonctionnalités inventées | ❌ Aucune. Les messages Flyway cités ont été vérifiés dans le jar. |
| `checkDocs` | ✅ |
