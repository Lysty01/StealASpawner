# Changelog

Toutes les modifications notables du projet sont consignées ici.

Le format suit [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/) et le projet utilise le [versionnage sémantique](https://semver.org/lang/fr/).

## [Non publié]

### Ajouté — Phase 1.4 : architecture des services

- `core.service` : `ServiceKey`, `ServiceRegistry` (registre typé par instance : doublons, services obligatoires/facultatifs, verrouillage après démarrage, nettoyage à l'arrêt ; pas de Service Locator global).
- `core.lifecycle` : `ServiceLifecycleManager` (ordre des dépendances, détection des dépendances manquantes et des cycles, nettoyage en ordre inverse après un échec, arrêt borné par service sur thread démon, arrêt idempotent), `ServiceDefinition`, `ServiceState`, `ServiceSnapshot`, `LifecycleException`, `Availability`, `PluginReadiness` (activé / infrastructure / base / services de gameplay / gameplay).
- `core.execution` : `TaskScope` (tâches d'une instance, résultats livrés sur le thread serveur uniquement si l'instance est active, aucune future terminée conservée), `ServerThreadExecutor`, `ScopeClosedException`.
- `core.result` : conventions `OperationStatus` et `OperationResult` ; `database.OperationFailures` (« rien d'exécuté » distinct de « résultat inconnu ») ; `database.DatabaseAvailability`.
- Plugin assemblé autour du cycle de vie : `configuration` → `database` → `tasks`, arrêt en ordre inverse ; ordre et niveaux de disponibilité journalisés au démarrage.
- `PackageDependencyTest` : sens des dépendances entre packages et absence de cycle vérifiés automatiquement.
- Tests : 196 unitaires (+70), 23 d'intégration par version MariaDB (+2).
- GitBook : page *Lifecycle & Availability* ; pages Administration, Installation, Troubleshooting, Database Status, Feature Status et Changelog mises à jour.

### Modifié — Phase 1.4

- `LogLevel` déplacé de `config` vers `logging` (suppression du cycle `config` ↔ `logging`).
- `DatabaseManager.shutdownBound()` expose la borne d'arrêt existante (aucun changement de comportement).

### Corrigé — Phase 1.4

- Surveillance MariaDB : une connexion devenue invalide pendant une coupure était remise dans le pool ; la première vérification après le retour de MariaDB pouvait échouer à tort. Elle est désormais évincée et la vérification est retentée une fois.

### Ajouté — Phase 1.3 : infrastructure MariaDB

- Dépendances d'exécution HikariCP 7.1.0, MariaDB Connector/J 4.0.0, Flyway 13.13.0 (`flyway-core`, `flyway-mysql`), chargées par le mécanisme `libraries` de Paper (liste générée depuis `build.gradle.kts`, aucune relocalisation).
- `database.yml` (6ᵉ fichier géré), base **désactivée par défaut** : hôte, port, base, compte, mot de passe (variable d'environnement prioritaire et obligatoire si renseignée), TLS (`verify-full` par défaut, `ssl-ca-file`), pool HikariCP, exécuteur SQL, surveillance. Validation complète, compte `root` refusé, secrets masqués partout (type `Secret`).
- Package `com.stealaspawner.database` : `DatabaseManager` (cycle de vie asynchrone, 7 états), `DatabaseService` (API asynchrone), `DatabaseExecutor` (threads dédiés, file bornée, refus immédiat en saturation), `TransactionManager` (commit/rollback, pas de rejeu d'un commit incertain, transactions imbriquées refusées), `HikariConnectionProvider`, `MigrationManager` (Flyway sans `clean`, sans `baselineOnMigrate`, validation stricte), `DatabaseHealth`, `DatabaseException`, infrastructure `repository` (`Jdbc`, `RowMapper`, `StatementBinder`, `MetadataRepository`).
- Migration `V1__initial_schema.sql` : table technique `sas_metadata` uniquement ; historique Flyway `sas_schema_history`.
- Surveillance périodique : `READY` ⇄ `DEGRADED`, journalisation sans spam, retour à `READY` après un aller-retour réussi, aucune écriture mise en attente ni rejouée.
- Arrêt borné de bout en bout, y compris quand MariaDB cesse de répondre (fermeture du pool limitée à 5 s).
- Commande `/sas database status` (permission `stealaspawner.admin.database.status`, défaut `op`, console autorisée), messages `database.status.*`.
- 79 tests unitaires (126 au total) et 21 tests d'intégration sur MariaDB réelle (Testcontainers ; CI sur MariaDB 11.8.10 et 10.11.20 ; échec si un test est ignoré).
- Wiki GitBook : Database Setup, MariaDB Installation, Database Configuration, Database Security, Database Status, Database Troubleshooting, `/sas database status`.

### Modifié — Phase 1.3

- `/sas reload` rejette le rechargement entier si `database.yml` diffère de la configuration active (redémarrage requis).
- Les messages d'usage de `/sas` listent les sous-commandes autorisées (placeholder `<usage>` dans `command.usage` et `command.unknown-subcommand`).
- Résumé de configuration : `6 files` et indicateur `database=enabled|disabled`.
- Langue de l'espace GitBook rétablie en anglais (`gitbook-docs.yaml`).

### Corrigé — Phase 1.3

- Statut de la phase 1.2 (validée et fusionnée via la PR #4) mis à jour dans la roadmap et son rapport.

### Ajouté — Phase 1.2 : gestion de la configuration YAML

- Package `com.stealaspawner.config` : `ConfigManager` (chargement transactionnel), `ConfigValidator` (validation stricte, sans I/O), `ConfigurationSnapshot` (état immuable), `ConfigIssue`, `ConfigValidationException`, `ReloadResult`, `ConfigFile`, `LogLevel`, `MessageKey`, `MessageManager`.
- Fichiers `config.yml`, `messages.yml` et fichiers réservés `spawners.yml`, `economy.yml`, `collectors.yml`, copiés au premier démarrage sans jamais écraser un fichier existant.
- Validation : types, champs obligatoires, valeurs autorisées, chaînes vides, version de format, syntaxe YAML (ligne et colonne), fichiers illisibles, cohérence de la langue entre `config.yml` et `messages.yml`. Diagnostics détaillés (fichier, chemin, raison, attendu, obtenu). Clés inconnues : avertissement, ignorées, conservées.
- Configuration invalide au démarrage : le plugin se désactive proprement sans modifier les fichiers.
- Commande `/stealaspawner reload` (alias `/sas reload`), permission `stealaspawner.admin.reload` (défaut : `op`), console autorisée, complétion réservée aux utilisateurs autorisés, aucun détail technique envoyé aux joueurs.
- Rechargement transactionnel : en cas d'erreur, l'ancienne configuration reste active.
- Messages MiniMessage personnalisables, préfixe configurable, placeholders nommés insérés en texte brut (aucune injection de balisage).
- Niveau de journalisation configurable (`WARNING`, `INFO`, `DEBUG`) et résumé de configuration optionnel.
- 47 tests JUnit / MockBukkit (contre 3 auparavant).
- Wiki GitBook : pages Configuration, Messages, Reserved Files, Troubleshooting et `/sas reload` ; pages Commands, Permissions, Administration, Installation, Feature Status, Changelog, Economy, Spawners et Collectors mises à jour.

### Modifié — Phase 1.2

- Messages console de démarrage et d'arrêt en anglais : `StealASpawner <version> enabled.` / `StealASpawner disabled.` (le message de démarrage est personnalisable).

### Corrigé — Synchronisation GitBook

- GitBook Git Sync refusait la branche `develop` : `gitbook-docs.yaml does not exist on this branch.` Ajout de `gitbook-docs.yaml` (configuration du site, validée contre le schéma officiel `https://api.gitbook.com/gitbook-docs.yaml`) : un espace « Official Wiki » associé à la racine du dépôt, où `.gitbook.yaml` pointe déjà vers `gitbook/`. Pages, `SUMMARY.md` et liens inchangés.
- `checkDocs` suit désormais la même résolution que GitBook (`gitbook-docs.yaml` → dossier de l'espace → `.gitbook.yaml` → `SUMMARY.md`) et vérifie la cohérence de `gitbook-docs.yaml`.

### Ajouté — Documentation GitBook

- Wiki officiel **Steal a Spawner — Official Wiki** en anglais dans `gitbook/` (13 pages : accueil, démarrage, installation, état des fonctionnalités, économie, spawners, collecteurs, factions, pillage, commandes, permissions, administration, changelog).
- `.gitbook.yaml` pour la synchronisation GitBook ↔ GitHub (Git Sync).
- Tâche Gradle `checkDocs`, exécutée par `./gradlew build` et par la CI : liens Markdown locaux, pages manquantes du `SUMMARY.md`, commandes et permissions de `plugin.yml` non documentées.
- Règles de maintenance de la documentation (`docs/DOCUMENTATION.md`) et modèle de fiche commande (`docs/templates/COMMAND_TEMPLATE.md`).

### Ajouté — Phase 1.1 : initialisation du projet

- Projet Gradle (Kotlin DSL, wrapper 9.9.2) ciblant Paper 1.21.11 et Java 21.
- Classe principale `com.stealaspawner.StealASpawnerPlugin` avec `onEnable()` / `onDisable()`.
- Descripteur `plugin.yml` (version injectée depuis Gradle, `softdepend` LuckPerms et Oraxen).
- Tests de démarrage et d'arrêt du plugin avec JUnit 6 et MockBukkit.
- Documentation : README, cahier des charges, roadmap, architecture, journal de développement.
- Intégration continue GitHub Actions : compilation et tests sur chaque Pull Request.
- Workflow Git `main` / `develop` / `feature/*` / `fix/*` et Conventional Commits.
- Rapport de fin d'étape `docs/rapports/RAPPORT_PHASE_1.1.md`.

### Corrigé

- CI : `./gradlew: Permission denied` (code 126) sur GitHub Actions. `gradlew` est maintenant enregistré comme exécutable dans Git (mode `100755`) et le workflow exécute `chmod +x ./gradlew` avant la compilation.
