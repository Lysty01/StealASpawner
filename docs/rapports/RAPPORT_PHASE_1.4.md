# Rapport de développement — Phase 1.4 : architecture des services et cycle de vie

| | |
|---|---|
| **Projet** | Steal a Spawner — plugin Paper 1.21.11 |
| **Phase** | 1.4 — Architecture des services métier, modularité et cycle de vie |
| **Date** | 28/11/2026 |
| **Version** | `0.1.0-SNAPSHOT` (inchangée, aucune release) |
| **Branche** | `feature/phase-1.4-services` (depuis `develop`, `e34bdc5`) |
| **Pull Request** | [#6](https://github.com/Lysty01/StealASpawner/pull/6) vers `develop` (non fusionnée) |
| **Statut** | ✅ Terminée — ⏳ en attente de validation |

## Résumé

| Indicateur | Résultat |
|---|---|
| `./gradlew clean build` | ✅ BUILD SUCCESSFUL |
| Tests unitaires et MockBukkit | ✅ **196 réussis**, 0 échec, 0 ignoré (126 existants conservés, 70 nouveaux) |
| Tests d'intégration MariaDB | ✅ **23 réussis** en local sur MariaDB 11.8.10 (21 existants et 2 nouveaux), 0 ignoré. CI sur 11.8.10 et 10.11.20 : voir § 18 |
| `checkDocs` | ✅ 40 fichiers Markdown, 197 liens, 26 pages GitBook, 1 commande, 2 permissions |
| Paper 1.21.11 réel | ✅ 11 points vérifiés (§ 17) |
| Conflit avec `develop` | ✅ Aucun (`develop` = `e34bdc5`, base de la branche) |
| Gameplay, tables métier, migrations, dépendances | Aucun ajout (conforme) |

---

## 1. Objectifs

Construire les fondations techniques qui permettront d'ajouter les futurs modules (Players, Economy, Spawners, Collectors, Factions, Claims, Raiding, Administration, Audit, Integrations) sans dépendances incontrôlées :
- registre de services ;
- cycle de vie ;
- disponibilité ;
- contextes d'exécution ;
- gestion des tâches ;
- conventions de résultat ;
- documentation des règles d'intégrité.

Aucune mécanique de gameplay n'est développée.

## 2. État initial du projet

- `develop` = `e34bdc5` (PR #5 fusionnée). Dépôt local propre.
- Build de référence : 126 tests unitaires et 21 tests d'intégration (MariaDB 11.8.10 locale), 0 échec, 0 ignoré.
- Composants existants :
  - `ConfigManager` (chargement transactionnel) ;
  - `MessageManager` (sans cycle de vie) ;
  - `DatabaseManager` (cycle de vie propre en 7 états, exécuteur SQL dédié, surveillance, arrêt borné) ;
  - commande `/sas` ;
  - assemblage manuel dans `StealASpawnerPlugin`.
- Statut de la phase 1.3 actualisé (validée, PR #5) ; résultats historiques conservés.

## 3. Architecture retenue

```
com.stealaspawner
├── StealASpawnerPlugin       racine de composition
├── core/                     ne dépend que de logging
│   ├── service/              ServiceKey, ServiceRegistry
│   ├── lifecycle/            ServiceDefinition, ServiceLifecycleManager, ServiceState, ServiceSnapshot,
│   │                         LifecycleException, Availability, PluginReadiness
│   ├── execution/            ServerThreadExecutor, TaskScope, ScopeClosedException
│   └── result/               OperationStatus, OperationResult
├── config/                   → logging
├── database/                 → config, core, logging (+ DatabaseAvailability, OperationFailures)
├── command/                  → config, core, database, logging
└── logging/                  (+ LogLevel, déplacé depuis config)
```

Services gérés : `configuration` → `database` → `tasks` (arrêt en ordre inverse). Diagrammes Mermaid et détails : [`docs/ARCHITECTURE.md`](../ARCHITECTURE.md), section « Architecture des services ».

## 4. Décisions techniques et justifications

| Décision | Justification |
|---|---|
| Pas de framework d'injection | Trois services gérés ; une racine de composition explicite reste lisible et testable |
| Registre typé par instance, utilisé seulement par l'assemblage | Typage, doublons, verrouillage, services facultatifs (futures intégrations) ; ce n'est pas un Service Locator |
| Cycle de vie déclaratif (`ServiceDefinition`) plutôt qu'une interface imposée aux classes | Aucune classe validée réécrite : `ConfigManager` et `DatabaseManager` sont déclarés par adaptateurs ; les objets simples n'ont pas d'état de cycle de vie |
| `ServiceState` (cycle de vie) distinct d'`Availability` (capacité à servir) | Le service SQL reste `RUNNING` pendant une coupure ; sa disponibilité est **dérivée** de `DatabaseState`, sans état dupliqué |
| Arrêt de chaque service sur thread démon, attendu au plus son délai | « Ne jamais attendre indéfiniment un service » ; le délai n'est qu'un plafond, donc aucun délai cumulatif |
| Délai d'arrêt évalué au moment de l'arrêt | La borne SQL dépend de `database.yml`, connue seulement après le chargement de la configuration |
| `DatabaseManager.shutdownBound()` ajouté | Le gestionnaire réutilise la borne de la phase 1.3 au lieu d'en inventer une seconde |
| `TaskScope` plutôt qu'un nouvel exécuteur | Réutilise l'exécuteur SQL et le thread serveur ; isole les instances ; aucun nouveau pool |
| Aucun exécuteur asynchrone non SQL | Aucun besoin actuel |
| Pas de bus d'événements | Aucun producteur ni consommateur ; les règles sont documentées pour plus tard |
| `OperationFailures` dans `database` | Placé dans `core`, il aurait créé une dépendance `core` → `database`, donc un cycle |
| `LogLevel` déplacé dans `logging` | Supprime un cycle `config` ↔ `logging` existant |
| Aucune migration, table, cache, configuration ni dépendance ajoutée | Aucune nécessité technique dans cette phase |

## 5. Fichiers créés

| Fichier | Rôle |
|---|---|
| `src/main/java/com/stealaspawner/core/service/ServiceKey.java`, `ServiceRegistry.java` | Registre typé |
| `src/main/java/com/stealaspawner/core/lifecycle/ServiceDefinition.java`, `ServiceLifecycleManager.java`, `ServiceState.java`, `ServiceSnapshot.java`, `LifecycleException.java`, `Availability.java`, `PluginReadiness.java` | Cycle de vie et disponibilité |
| `src/main/java/com/stealaspawner/core/execution/ServerThreadExecutor.java`, `TaskScope.java`, `ScopeClosedException.java` | Contextes d'exécution, tâches de l'instance |
| `src/main/java/com/stealaspawner/core/result/OperationStatus.java`, `OperationResult.java` | Conventions de résultat |
| `src/main/java/com/stealaspawner/database/DatabaseAvailability.java`, `OperationFailures.java` | Disponibilité dérivée, conversion des erreurs |
| `src/test/java/…/core/service/ServiceRegistryTest.java` | 8 tests |
| `src/test/java/…/core/lifecycle/ServiceLifecycleManagerTest.java`, `PluginReadinessTest.java` | 23 + 6 tests |
| `src/test/java/…/core/execution/TaskScopeTest.java`, `ServerThreadExecutorTest.java` | 9 + 2 tests |
| `src/test/java/…/database/OperationFailuresTest.java` | 9 tests |
| `src/test/java/…/PluginLifecycleTest.java`, `PackageDependencyTest.java` | 7 + 3 tests |
| `src/integrationTest/java/…/database/ServiceLifecycleIntegrationTest.java` | 2 tests sur MariaDB réelle |
| `gitbook/administration/lifecycle.md` | Page GitBook *Lifecycle & Availability* |
| `docs/rapports/RAPPORT_PHASE_1.4.md` | Ce rapport |

## 6. Fichiers modifiés

| Fichier | Modification |
|---|---|
| `StealASpawnerPlugin.java` | Racine de composition : registre, cycle de vie, disponibilité, `TaskScope`, journal de l'ordre et des niveaux, accesseurs `tasks()`, `readiness()`, `services()` |
| `database/DatabaseManager.java` | `shutdownBound()` (ajout) ; correctif de la surveillance (§ 21) |
| `config/LogLevel.java` → `logging/LogLevel.java` | Déplacement (suppression d'un cycle) ; imports mis à jour dans `ConfigValidator`, `ConfigurationSnapshot`, `PluginLog` et 3 tests |
| `testutil/FakeConnectionProvider.java` | Connexions « périmées » simulées |
| `database/DatabaseManagerTest.java` | +5 tests (disponibilité, borne d'arrêt, connexion périmée) |
| 7 pages GitBook | `SUMMARY.md`, Administration, Installation, Troubleshooting, Database Status, Feature Status, Changelog |
| `README.md`, `CHANGELOG.md`, `docs/ROADMAP.md`, `docs/ARCHITECTURE.md`, `docs/DEVELOPMENT_LOG.md`, `docs/rapports/RAPPORT_PHASE_1.3.md` | Documentation, statut de la phase 1.3 |

Aucun test existant n'a été supprimé ni affaibli : seuls des imports ont été mis à jour, après le déplacement de `LogLevel`.

## 7. Registre des services

`ServiceRegistry` : enregistrement explicite avec une `ServiceKey<T>`, récupération typée, détection des doublons et des types incohérents, `require` (obligatoire, exception explicite) ou `find` (facultatif, `Optional`), verrouillage après `onEnable`, `clear()` idempotent à l'arrêt (le registre est alors fermé). Il appartient à une instance, n'est jamais statique, et seule la racine de composition l'utilise pour injecter les dépendances de la commande. `keys()` renvoie une copie immuable.

## 8. Cycle de vie

États : `NEW`, `STARTING`, `RUNNING`, `FAILED`, `STOPPING`, `STOPPED`.

| Exigence | Mise en œuvre et test |
|---|---|
| Identifier les dépendances et l'ordre | Tri topologique, égalité départagée par l'ordre d'enregistrement (`servicesStartInDependencyOrder`, `independentServicesKeepTheirRegistrationOrder`) |
| Dépendance manquante, cycle | Détectés avant tout démarrage, membres du cycle nommés (`missingDependencyIsReportedBeforeAnythingStarts`, `dependencyCycleIsReportedWithItsMembers`) |
| Échec d'initialisation et nettoyage | Le service en échec et ceux déjà démarrés sont arrêtés en ordre inverse (`failedStartStopsTheStartedServicesInReverseOrderIncludingTheFailedOne`) |
| Arrêt en ordre inverse | `servicesStopInReverseOrder` |
| Double démarrage / arrêt | `secondStartIsRefused`, `secondStopIsIgnored`, `stopBeforeStartIsHarmless` |
| Erreur pendant l'arrêt | Journalisée, les autres services s'arrêtent (`errorDuringStopIsReportedAndTheOtherServicesStillStop`) |
| Jamais d'attente infinie | Délai respecté pour un service bloqué (`stopTimeoutIsRespectedAndTheShutdownContinues`) |
| Pas de délais cumulés | `shutdownOnlyTakesTheTimeTheServicesActuallyNeed` ; intégration `lifecycleShutdownAddsNoDelayWhenMariaDbIsSilent` |
| Pas de fuite de threads | `stopThreadsDoNotLeak`, `shutdownStopsEveryServiceAndLeavesNoThread` |

## 9. Dépendances

```
configuration ──► database ──► tasks
      └──────────────────────────►┘
```

Packages : `logging` ← `core` ← `database` ; `logging` ← `config` ← `database` ← `command` ; la racine assemble le tout. `PackageDependencyTest` vérifie depuis les sources les directions autorisées et l'absence de cycle. Il aurait détecté le cycle `config` ↔ `logging` hérité de la phase 1.2, désormais supprimé.

## 10. Disponibilité

`PluginReadiness` distingue cinq niveaux. Exemple réel (Paper, base désactivée) :

```
Readiness: enabled=true, infrastructure=available, database=unavailable (database disabled in database.yml),
gameplay services=unavailable (no gameplay module is installed yet), gameplay=unavailable (database disabled in database.yml)
```

- **Base** : disponibilité dérivée de `DatabaseState` par `DatabaseAvailability` (`READY` disponible, `INITIALIZING`/`DEGRADED` dégradée, `DISABLED`/`FAILED`/`STOPPED` indisponible). Aucun état dupliqué.
- **Refus des opérations** : convention `Availability.requireAll(...)` puis `OperationResult.failure(SERVICE_UNAVAILABLE, raison)`. Jamais de résultat fictif.
- **Tests** : service prêt, indisponible, base désactivée, base dégradée puis rétablie, refus avant initialisation (`PluginReadinessTest`, `availabilityFollowsTheDatabaseStateWithoutDuplicatingIt`, intégration `availabilityFollowsTheRealDatabaseThroughAnOutage`).

## 11. Gestion des threads

| Contexte | Mécanisme |
|---|---|
| Thread serveur | `ServerThreadExecutor` (extrait de la classe principale, même comportement), `TaskScope.onServerThread` |
| Exécuteur SQL | Inchangé : `DatabaseService.supplyAsync` / `transactionAsync` |
| Asynchrone non SQL | Aucun (pas de besoin) ; pas de pool commun pour un travail critique |

`TaskScope` :
- il suit les opérations sans garder les futures terminées ;
- il livre les résultats sur le thread serveur seulement si l'instance est active au moment de l'exécution ;
- il journalise les exceptions des callbacks ;
- il refuse les nouvelles tâches à l'arrêt ;
- son `close()` ne prétend pas annuler une requête JDBC (`ScopeClosedException` signifie « résultat non livré »).

Les contrats de threading sont documentés dans la Javadoc et dans ARCHITECTURE.md.

Tests :
- exécution dans le contexte attendu ;
- retour sur le thread principal ;
- propagation des exceptions, y compris un `COMMIT_UNCERTAIN` conservé tel quel ;
- refus pendant l'arrêt ;
- absence de callback après désactivation, y compris pour un callback déjà planifié ;
- isolation de deux instances, unitaire et MockBukkit.

## 12. Gestion des erreurs

- `OperationStatus` : erreurs attendues (`INVALID_INPUT`, `NOT_FOUND`, `PERMISSION_DENIED`, `CONFLICT`, `SERVICE_UNAVAILABLE`, `BUSY`), journalisées sans stack trace, et erreurs techniques (`INTERNAL_ERROR`, `OUTCOME_UNKNOWN`).
- `OperationResult` : type scellé, jamais `null`.
- `OperationFailures` : conversion qui sépare « rien n'a été exécuté » de « résultat inconnu », selon le mode (lecture, transaction, écriture auto-commit). Une connexion perdue pendant une transaction non validée donne `SERVICE_UNAVAILABLE`, car InnoDB l'annule. En auto-commit, c'est `OUTCOME_UNKNOWN`. Un commit incertain est toujours `OUTCOME_UNKNOWN`.
- Les erreurs de démarrage des services sont journalisées en une ligne, sans secret.

## 13. Événements

**Non implémentés, par décision** : aucun producteur ni consommateur n'existe. Les règles d'un futur mécanisme sont documentées :
- abonnements typés ;
- isolation des instances ;
- thread serveur ;
- file bornée ;
- exceptions isolées ;
- nettoyage ;
- publication uniquement après commit, un événement n'étant jamais une preuve de persistance.

## 14. Arrêt et isolation

- Ordre d'arrêt : `tasks` (plus aucun résultat livré), puis `database` (garanties de la phase 1.3 intactes), puis `configuration`.
- Tous les threads sont démons.
- Chaque service a un plafond ; le service SQL fournit sa borne (`shutdownBound()` + 2 s de marge).
- **Aucun délai ajouté par le gestionnaire** : avec un MariaDB muet, l'arrêt via le cycle de vie reste inférieur à la borne SQL (test d'intégration).
- Le défaut de fermeture bloquante du pool n'est pas réintroduit (les tests de la phase 1.3 passent toujours).
- La distinction entre arrêt du plugin et libération complète est conservée.
- Aucun ancien callback n'atteint une nouvelle instance (test MockBukkit avec deux serveurs successifs).

## 15. Tests unitaires

**196 réussis, 0 échec, 0 ignoré.**

| Classe | Tests | Comportements vérifiés |
|---|---|---|
| 126 tests des phases 1.1-1.3 | 126 | Conservés (aucun retiré, aucun affaibli) |
| `ServiceRegistryTest` | 8 | Enregistrement, récupération typée, service absent, doublon, mauvais type, facultatif absent, verrouillage, nettoyage, copie immuable |
| `ServiceLifecycleManagerTest` | 23 | Ordre, ordre inverse, dépendance manquante, cycle, auto-dépendance, échec partiel et nettoyage, double démarrage et double arrêt, arrêt avant démarrage, enregistrement tardif ou en double, erreur pendant l'arrêt, délai respecté, aucun délai cumulé, délai invalide, fuite de threads, disponibilité, sonde en échec, diagnostics |
| `PluginReadinessTest` | 6 | Avant démarrage, sans module de gameplay, tous niveaux disponibles, base dégradée puis rétablie, base désactivée, plugin désactivé, combinaison |
| `TaskScopeTest` | 9 | Thread serveur, erreur incertaine conservée, exception de callback journalisée, futures oubliées, refus après fermeture, callbacks abandonnés, aucune fausse annulation, idempotence, isolation de deux instances |
| `ServerThreadExecutorTest` | 2 | Planification jamais en ligne, abandon après désactivation |
| `OperationFailuresTest` | 9 | Refus avant exécution, commit incertain, perte de connexion selon le mode, erreur SQL en transaction, résultat non livré, cause conservée, erreur inattendue, conventions, couverture de toutes les raisons |
| `DatabaseManagerTest` (ajouts) | +5 | Disponibilité dérivée, couverture des états, borne d'arrêt, connexion périmée évincée (`READY` en une vérification), retentative limitée |
| `PluginLifecycleTest` | 7 | Ordre réel du plugin, niveaux de disponibilité, arrêt complet sans thread restant, échec de configuration avant la base, callback après désactivation, retour sur le thread serveur, isolation de deux instances |
| `PackageDependencyTest` | 3 | Directions autorisées, absence de cycle, packages déclarés |

## 16. Tests d'intégration

**23 réussis, 0 échec, 0 ignoré**, en local sur MariaDB 11.8.10 (serveur portable officiel). En CI, Testcontainers les exécute sur 11.8.10 et 10.11.20 (§ 18).

- 21 tests existants : régression complète (connexions, HikariCP, Flyway, transactions, rollbacks, reconnexion, arrêt avec requête bloquée, arrêt avec MariaDB muet, identifiants, TLS).
- `ServiceLifecycleIntegrationTest` (2 nouveaux) :
  - disponibilité suivant une vraie coupure puis un rétablissement, avec un cycle de vie qui reste `RUNNING` ;
  - arrêt via le gestionnaire avec un MariaDB muet, **sans délai ajouté**.

  Le premier de ces deux tests a révélé le défaut de surveillance corrigé au § 21.

## 17. Tests Paper réels

Paper 1.21.11 build 132, Java 21, MariaDB 11.8.10 locale. JAR final rejoué après le dernier changement de code.

| # | Scénario | Résultat observé |
|---|---|---|
| 1 | Démarrage, MariaDB désactivée | `Services started: configuration -> database -> tasks`, statut `DISABLED`, arrêt propre ✅ |
| 2 | Démarrage, MariaDB disponible | `Database ready … (0 migration(s) applied now)`, statut `READY` ✅ |
| 3 | Démarrage, MariaDB inaccessible | `FAILED` en 5 s, `Connection refused`, plugin actif et services SQL bloqués ✅ |
| 3 bis | Mauvais mot de passe | `FAILED`, `Access denied`, aucun mot de passe dans les logs ✅ |
| 4 | Ordre d'initialisation | `configuration -> database -> tasks` à chaque démarrage ✅ |
| 5 | États de disponibilité | Ligne `Readiness:` correcte selon le cas (`database=unavailable (disabled)`, `degraded (database is starting)`) ✅ |
| 6 | `/sas reload` | Succès sans changement ; changement de `maximum-pool-size` refusé, valeur active conservée ✅ |
| 7 | `/sas database status` | `DISABLED`, `READY`, `FAILED`, `DEGRADED` affichés correctement ✅ |
| 8 | Perte de MariaDB | `Database connection lost…`, `DEGRADED` ✅ |
| 9 | Rétablissement | `Database connection restored after 1 failed check(s)`, `READY` ✅ |
| 10 | Arrêt propre | `Database connections closed.`, `StealASpawner disabled.` ✅ |
| 11 | Redémarrage complet | Nouveau démarrage sans migration, services dans le même ordre ✅ |

Aucune régression sur les commandes et fonctionnalités existantes. Aucune exception inattendue dans les logs.

## 18. Résultats CI par commit

| Commit | Contenu | Build | MariaDB 11.8.10 | MariaDB 10.11.20 |
|---|---|---|---|---|
| `50e167a` (tête à la création de la PR) | Code, tests et documentation de la phase | Voir PR #6 | Voir PR #6 | Voir PR #6 |
| *(ce rapport)* | Rapport de phase | Voir PR #6 | Voir PR #6 | Voir PR #6 |

Le statut définitif est donné sur la PR et dans le message de fin de phase. Correction automatique autorisée (3 tentatives au maximum, dernier commit uniquement) : aucune utilisée au moment de la rédaction.

## 19. Documentation GitBook

- **Nouvelle page** *Lifecycle & Availability* : niveaux de préparation, ordre de démarrage, dépendance à la base, arrêt, comportement du reload, dépannage des services indisponibles.
- **Pages mises à jour** : `SUMMARY.md`, Administration (pages, comportement, messages console), Installation (lignes console, renvoi), Troubleshooting (renvoi), Database Status (place de la base dans l'arrêt), Feature Status (nouvelle ligne), Changelog (phase 1.4).
- Aucune commande inventée, aucun module futur présenté comme disponible.
- `checkDocs` : OK.

Les détails destinés aux développeurs sont dans ARCHITECTURE.md.

## 20. Problèmes rencontrés

| # | Problème |
|---|---|
| 1 | Cycle de packages `config` ↔ `logging` existant depuis la phase 1.2 (`PluginLog` utilisait `config.LogLevel`) |
| 2 | Surveillance MariaDB : une connexion invalide après une coupure était remise dans le pool. HikariCP ne revalide pas une connexion utilisée il y a moins de 500 ms, donc la première vérification après le retour de MariaDB échouait. |
| 3 | `OperationFailures` initialement placé dans `core` : aurait créé une dépendance `core` → `database` |
| 4 | Conflit de nom entre le composant `value()` du record `Success` et une méthode par défaut de l'interface |
| 5 | Délai d'arrêt du service SQL inconnu à l'enregistrement (il dépend de la configuration, chargée ensuite) |
| 6 | Une apostrophe dans un texte a cassé une commande shell pendant la rédaction de la documentation |

## 21. Corrections apportées

| # | Correction |
|---|---|
| 1 | `LogLevel` déplacé dans `logging` (commit `9bd47bd`) ; `PackageDependencyTest` empêche la réapparition d'un cycle |
| 2 | Connexion invalide évincée et vérification retentée une fois ; le retour en `READY` exige toujours un aller-retour réussi (commit `016b692`, 2 tests unitaires et 1 test d'intégration) |
| 3 | `OperationFailures` placé dans `database` |
| 4 | Méthode renommée `successValue()` |
| 5 | Délai d'arrêt évalué au moment de l'arrêt (`Supplier<Duration>`) et `DatabaseManager.shutdownBound()` |
| 6 | Texte écrit avec l'outil d'écriture de fichiers, puis inséré |

## 22. Limites connues

- **Fonctionnalités développées** : registre, cycle de vie, disponibilité, `TaskScope`, conventions de résultat, assemblage. **Conventions seulement**, sans code : frontières des futurs modules, caches, identifiants, idempotence, événements, notifications de reload.
- **Gameplay** : le niveau « gameplay » est toujours indisponible, faute de module de gameplay.
- **Arrêt d'un service** : un `stop()` qui dépasse son délai continue en arrière-plan, sur un thread démon. Le gestionnaire ne peut pas l'interrompre de force.
- **Contrainte sur `stop()`** : il s'exécute hors du thread serveur et ne doit pas utiliser l'API Bukkit. Bukkit désinscrit lui-même les listeners et les tâches du plugin.
- **Références** : un callback capturé par `TaskScope` reste référencé jusqu'à la fin de son opération (au plus `socket-timeout-ms`), même après l'arrêt.
- **Disponibilités** : elles sont calculées à la demande. Aucune notification de changement d'état n'est émise (pas de besoin actuel).
- **400 joueurs** : objectif non validé (aucun test de charge). Cette phase n'ajoute aucune tâche périodique, aucun pool et aucune file non bornée.
- **Tests côté joueur** : toujours limités à MockBukkit (pas de client Minecraft).

## 23. Commits

| Hash | Message |
|---|---|
| `64a2d7b` | `chore: finalize phase 1.3 validation status` |
| `8ad872d` | `feat(core): add typed service registry and service lifecycle management` |
| `32ebce8` | `feat(core): add task scope, server-thread executor and operation result conventions` |
| `016b692` | `fix(database): evict invalid connections during health checks` |
| `2b26712` | `feat(core): assemble the plugin around the service lifecycle` |
| `9bd47bd` | `refactor(logging): move LogLevel to the logging package to remove a package cycle` |
| `50e167a` | `docs: document phase 1.4 service architecture, lifecycle and conventions` |
| *(ce rapport)* | `docs: add phase 1.4 development report` |

Le build est vérifié à l'état du commit `016b692` (isolé du reste) et à l'état final.

## 24. Pull Request

[#6 — feat: Phase 1.4 - Service architecture and lifecycle](https://github.com/Lysty01/StealASpawner/pull/6) : `feature/phase-1.4-services` → `develop`. **Non fusionnée.**

## 25. Éléments restant à valider

1. **Relire et valider** la PR #6 et le résultat CI du dernier commit (MariaDB 10.11.20 et 11.8.10).
2. **Choix d'architecture** : registre réservé à la racine de composition, `stop()` hors du thread serveur, absence de bus d'événements et d'exécuteur non SQL.
3. **Correctif de surveillance** (§ 21 n° 2), qui touche un composant de la phase 1.3.
4. **Déplacement de `LogLevel`** (changement de package, sans effet sur la configuration).
5. **Conventions d'idempotence** à confirmer avant la phase économique.
6. Instructions de la **phase 1.5**.

---

## Vérification de la documentation (règle permanente)

| Question | Réponse |
|---|---|
| Startup lifecycle, service availability, database dependency | ✅ *Lifecycle & Availability* |
| Startup and shutdown behaviour, reload behaviour | ✅ |
| Troubleshooting unavailable services | ✅ |
| Commande ou module futur présenté comme disponible | ❌ Aucun |
| Détails développeurs dans ARCHITECTURE.md | ✅ |
| `checkDocs` | ✅ |
