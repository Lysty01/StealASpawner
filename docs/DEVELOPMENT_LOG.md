# Journal de développement — Steal a Spawner

Une entrée par étape : objectif, réalisation, vérifications, problèmes rencontrés.

---

## 2026-11-23 — Phase 1.1 : initialisation du projet

**Branche :** `feature/phase-1.1-init` (depuis `develop`)

### Objectif

Créer le squelette du plugin Paper 1.21.11, la documentation, le workflow Git et la CI, sans aucune fonctionnalité de jeu.

### Versions vérifiées (dépôts officiels, 23/11/2026)

| Outil | Version | Source |
|---|---|---|
| Paper API | `1.21.11-R0.1-SNAPSHOT` | repo.papermc.io |
| Java | 21 (Temurin 21.0.13 en local) | exigence Paper 1.21.11 |
| Gradle | 9.9.2 (version courante) | services.gradle.org |
| JUnit | 6.1.3 (dernière version stable) | Maven Central |
| MockBukkit | `mockbukkit-v1.21` 4.116.3 | Maven Central |

### Réalisé

- Projet Gradle Kotlin DSL + wrapper 9.9.2 (checksum du `gradle-wrapper.jar` vérifié contre celui publié par Gradle).
- `StealASpawnerPlugin` avec `onEnable()` / `onDisable()` (simples logs).
- `plugin.yml` avec `softdepend: [LuckPerms, Oraxen]`.
- 3 tests MockBukkit : activation, métadonnées (nom, version), désactivation.
- Documentation complète et CI GitHub Actions.

### Vérifications

- `./gradlew clean build` : **BUILD SUCCESSFUL**.
- Tests : 3 exécutés, 0 échec.
- Test réel sur serveur **Paper 1.21.11 build 132** (canal STABLE, checksum SHA-256 vérifié), Java 21 :
  - chargement, activation (`StealASpawner v0.1.0-SNAPSHOT activé.`) et présence dans `/plugins` ;
  - serveur prêt en 14,5 s ;
  - `stop` : désactivation propre (`StealASpawner désactivé.`) puis sauvegarde des mondes ;
  - aucune erreur ni aucun avertissement liés au plugin.

### Problèmes rencontrés

- MockBukkit ne peut pas charger une classe principale `final` (il la sous-classe) : le modificateur `final` a été retiré.
- Le dossier local contenait déjà un wrapper Gradle et des dossiers `build/` / `.gradle/` issus d'une tentative précédente, sans sources. Rien n'a été supprimé : le wrapper (authentique) a été conservé, `build/` et `.gradle/` sont ignorés par Git.
- Lors du test serveur, les accents des logs s'affichaient mal (`activ�`) dans la console Windows redirigée : il s'agit d'un problème d'encodage de la console, pas du plugin. À surveiller selon l'hébergeur (lancer Java avec `-Dstdout.encoding=UTF-8` au besoin).
- **CI en échec sur la Pull Request #1** : `./gradlew: Permission denied` (code 126). Cause : le dépôt a été créé sous Windows, où Git ignore les permissions (`core.filemode=false`) ; `gradlew` a donc été enregistré en mode `100644` (non exécutable) et le runner Linux de GitHub Actions refusait de l'exécuter. Correction : `git update-index --chmod=+x gradlew` (mode `100755` vérifié avec `git ls-files -s`) et ajout d'une étape `chmod +x ./gradlew` dans le workflow, par sécurité. Aucun code Java modifié.
- Paper signale que 1.21.11 a 6 versions de retard sur la dernière stable (26.3). La cible 1.21.11 reste celle définie par le cahier des charges.

---

## 2026-11-23 — Documentation GitBook : structure initiale

**Branche :** `docs/gitbook-init` (depuis `develop`, après fusion de la PR #1)

### Objectif

Créer le wiki officiel *Steal a Spawner — Official Wiki* (anglais), synchronisable avec GitHub, documentant uniquement ce qui existe réellement, et mettre en place un contrôle automatique de la documentation. Aucun code Java modifié.

### Réalisé

- Dossier `gitbook/` : 13 pages + `SUMMARY.md`, réparties dans les 11 sections demandées.
- `.gitbook.yaml` (racine `./gitbook/`) pour GitBook Git Sync.
- État réel documenté : le plugin démarre et s'arrête, **aucune commande, aucune permission, aucun fichier de configuration**. Les mécaniques du cahier des charges sont marquées 🛠️ **Planned** ; les factions sont signalées comme non spécifiées.
- Conventions visuelles : ✅ Available / 🛠️ Planned, 🟢 Player / 🟣 Premium / 🔴 Admin, encadrés GitBook, commandes en blocs de code.
- Tâche Gradle `checkDocs` branchée sur `check` (donc exécutée par la CI existante).
- `docs/DOCUMENTATION.md` (règles de maintenance) et `docs/templates/COMMAND_TEMPLATE.md`.

### Vérifications

- `./gradlew checkDocs` : 21 fichiers Markdown, 66 liens locaux, 13 pages GitBook, 0 commande, 0 permission → OK.
- Test négatif : un lien cassé, une page hors `SUMMARY.md`, une commande et une permission non documentées ajoutés temporairement → les 4 problèmes sont détectés et le build échoue. Fichiers de test retirés ensuite.

### Problèmes rencontrés

- Python absent du poste : le contrôle des liens a été écrit en Kotlin (tâche Gradle), ce qui évite toute dépendance supplémentaire en local comme en CI.
- Le wiki n'est **pas publié** : la connexion GitBook ↔ GitHub doit être faite par le responsable du projet depuis son compte GitBook.

---

## 2026-11-23 — Correctif : synchronisation GitBook

**Branche :** `fix/gitbook-sync` (depuis `develop`, après fusion de la PR #2)

### Problème

Git Sync (app.gitbook.com) reconnaissait le dépôt et la branche `develop`, mais affichait `gitbook-docs.yaml does not exist on this branch.`

### Analyse

- Documentation officielle *Content configuration* et schéma `https://api.gitbook.com/gitbook-docs.yaml` consultés : Git Sync utilise désormais `gitbook-docs.yaml` (site → espaces → dossiers), puis `.gitbook.yaml` (configuration d'un espace), puis `SUMMARY.md`.
- Un espace peut être placé directement à la racine de `site.structure` (site sans section), avec un seul espace `default: true`.

### Réalisé

- `gitbook-docs.yaml` : site « Steal a Spawner — Official Wiki », espace `space-official-wiki` associé à `./`. Le `.gitbook.yaml` existant (`root: ./gitbook/`) s'applique sans modification.
- `checkDocs` : résolution identique à celle de GitBook et contrôles de cohérence de `gitbook-docs.yaml`.
- `docs/DOCUMENTATION.md`, `docs/ARCHITECTURE.md`, `CHANGELOG.md` et le rapport GitBook (§ 13) mis à jour.

### Vérifications

- `gitbook-docs.yaml` **valide** contre le schéma officiel (validateur JSON Schema 2020-12, projet jetable hors dépôt) ; deux contre-exemples rejetés.
- Tests négatifs de `checkDocs` : 4 scénarios, toutes les erreurs détectées.
- `./gradlew clean build` : BUILD SUCCESSFUL, 3 tests sur 3. Aucune page, aucun lien et aucun code Java modifiés.

### Problèmes rencontrés

- Ni Python ni Node.js sur le poste pour valider le schéma : validation faite avec une bibliothèque Java dans un projet temporaire, sans ajouter de dépendance au projet.

---

## 2026-11-23 — Phase 1.2 : gestion de la configuration YAML

**Branche :** `feature/phase-1.2-config` (depuis `develop`, `e3e100e`)

### Objectif

Gestionnaire de configuration YAML modulaire : création des fichiers par défaut, chargement, validation stricte, rechargement transactionnel, messages personnalisables, commande `/sas reload`, tests et documentation. Aucune fonctionnalité de gameplay.

### État initial constaté

- `develop` contient 3 commits `GITBOOK-SITE` créés par GitBook : `gitbook-docs.yaml` réécrit sans commentaires ni guillemets, et `language: fr` pour l'espace (le contenu du wiki est en anglais). Clé `space-official-wiki` conservée. Non modifié dans cette phase : à arbitrer par le responsable du projet.
- `checkDocs` opérationnel (13 pages, 0 commande, 0 permission).

### Réalisé

- Packages `config`, `command`, `logging` (voir `docs/ARCHITECTURE.md`).
- 5 fichiers YAML par défaut ; les 3 fichiers réservés ne contiennent que `config-version: 1` et les règles officielles en commentaire.
- Politique explicite : valeur invalide → erreur (jamais remplacée) ; valeur optionnelle absente → défaut + avertissement ; message absent → message intégré + avertissement ; clé inconnue → avertissement, ignorée, conservée.
- `/stealaspawner reload` (alias `/sas`), permission `stealaspawner.admin.reload` (`op`).
- GitBook : 5 nouvelles pages, 10 pages mises à jour, `SUMMARY.md` étendu (18 pages).

### Vérifications

- `./gradlew clean build` : BUILD SUCCESSFUL ; 47 tests, 0 échec ; `checkDocs` : 29 fichiers Markdown, 126 liens locaux, 18 pages, 1 commande, 1 permission.
- Serveur Paper 1.21.11 build 132 réel : création des 5 fichiers, reload valide, reload invalide (ancien état conservé, prouvé par le préfixe), messages d'usage et d'erreur, reload après correction, démarrage avec configuration invalide (plugin désactivé, fichier intact).

### Problèmes rencontrés

- MockBukkit nomme le dossier de données `<nom>-<version>` : test de démarrage invalide adapté.
- La console Paper n'affiche pas les niveaux inférieurs à INFO : le mode `DEBUG` écrit des lignes `[DEBUG]` au niveau INFO.
- Quand le plugin est désactivé (configuration invalide au démarrage), Bukkit répond lui-même à `/sas` (« plugin is disabled ») : comportement standard, documenté dans le dépannage.

---

## 2026-11-28 — Phase 1.3 : infrastructure MariaDB

**Branche :** `feature/phase-1.3-database` (depuis `develop`, `70bcd3e`)

### Préparation

- Build de référence : 47 tests, 0 échec.
- Statut de la phase 1.2 actualisé (validée, PR #4) ; résultats historiques conservés.
- `gitbook-docs.yaml` : `language: fr` (modifié par GitBook) remis à `en`, valeur autorisée par le schéma officiel. Risque signalé : si la langue est de nouveau changée dans l'interface GitBook, GitBook réécrira le fichier (commit `GITBOOK-SITE`).

### Versions vérifiées (Maven Central, Docker Hub, mariadb.org — 28/11/2026)

HikariCP 7.1.0 · MariaDB Connector/J 4.0.0 (Java 17+) · Flyway 13.13.0 (`flyway-core` sans dépendance obligatoire, `flyway-mysql` contenant `MariaDBDatabaseType`) · Testcontainers 2.0.5 (`org.testcontainers.mariadb.MariaDBContainer`) · images `mariadb:11.8.10` et `mariadb:10.11.20` (LTS).

### Réalisé

- Packaging : `libraries` de Paper (liste générée), vérification du `PluginClassLoader` de Paper (ressources des bibliothèques visibles par ServiceLoader).
- Configuration `database.yml`, validation, secrets, reload refusé en cas de changement.
- Package `database` complet, migration V1, commande `/sas database status`.
- Tests unitaires (73 nouveaux), tests d'intégration (19), job CI d'intégration (matrice 11.8.10 / 10.11.20).
- 7 pages GitBook créées, 12 mises à jour.

### Vérifications

- `./gradlew clean build` : 120 tests, 0 échec, 0 ignoré ; `checkDocs` OK (37 fichiers, 177 liens, 25 pages, 1 commande, 2 permissions).
- `./gradlew integrationTest` contre MariaDB 11.8.10 réelle (portable Windows, serveur externe) : 19 exécutés, 0 ignoré, 0 échec.
- Paper 1.21.11 réel : 10 scénarios validés (désactivée, disponible, injoignable, mauvais identifiants, migrations, redémarrage, coupure, rétablissement, statut, arrêt).

### Problèmes rencontrés

- Ni Docker ni MariaDB sur le poste : MariaDB 11.8.10 portable officielle (checksum vérifié) utilisée en local ; Testcontainers réservé à la CI.
- Le dossier temporaire avait été vidé : Paper 1.21.11 build 132 re-téléchargé (checksum vérifié).
- `ignoreMigrationPatterns()` ambigu en Java (surcharges varargs) : `new String[0]`.
- Message Flyway sur plusieurs lignes : le détail (checksum) était perdu ; résumé sur une ligne.
- Test de saturation involontaire (300 opérations pour une file de 256) : comportement correct (`OVERLOADED`), test ramené sous la capacité.
- Avertissement MariaDB « Name 'pk_sas_metadata' ignored for PRIMARY key » : nom de contrainte retiré de la V1 (jamais appliquée hors bases de test).
- Latence « unknown » juste après le démarrage : mesurée dès la requête de version ; affichage « < 1 ms ».

### Correctif CI (PR #5)

- Job `Tests d'intégration MariaDB 10.11.20` en échec, build et job 11.8.10 verts. Log : `Trying to connect with ssl, but ssl not enabled in the server` lors du contrôle de démarrage Testcontainers (`initializationError`, aucun test exécuté).
- Cause : MariaDB Connector/J 4 active TLS par défaut ; MariaDB 10.11 n'a pas TLS configuré d'origine.
- Correction : `withUrlParam("sslMode", "disable")` sur le conteneur de test. Le plugin est inchangé : `verify-full` refuse volontairement un serveur sans TLS. Cas documenté dans GitBook (configuration et dépannage).
- Vérification locale : 120 tests unitaires, 19 tests d'intégration (MariaDB 11.8.10), `checkDocs` OK. Le passage sur 10.11 n'est vérifiable qu'en CI (pas de Docker local).

### CI verte et revue ciblée

- CI sur `2588bb5` : build ✅, intégration MariaDB 11.8.10 ✅ (19/19), MariaDB 10.11.20 ✅ (19/19), 0 test ignoré. Correction automatique : 1 tentative sur 3.
- Revue des points d'attention (Flyway sur Paper, transactions, reconnexion, thread principal, fermeture, identifiants) :
  - **Défaut corrigé** : MariaDB Connector/J découpe les options de l'URL sur `&` ; un chemin `ssl-ca-file` contenant `&` était tronqué silencieusement. Il est désormais refusé par la validation (les espaces sont transmis intacts, vérifié avec le parseur du pilote).
  - **Défaut corrigé** : l'arrêt n'attendait pas la fin du thread de surveillance ; attente bornée ajoutée.
  - Tests ajoutés : chemin de CA (`&`, espaces, URL sans identifiant), arrêt de tous les threads `StealASpawner-DB*`, `serverThread()` planifié sur le thread principal et ignoré après désactivation. 125 tests unitaires, 19 d'intégration.

### Vérifications avant validation définitive

- CI de `7e542fb` : build ✅, MariaDB 11.8.10 ✅ 19/19, MariaDB 10.11.20 ✅ 19/19, 0 ignoré.
- TLS désactivé uniquement dans l'infrastructure de test (`src/integrationTest`) ; aucune classe de test dans le JAR ; production en `verify-full` par défaut.
- **Défaut trouvé** par un nouveau test d'intégration (proxy TCP en mode « trou noir ») : l'arrêt durait 29,5 s (= `socket-timeout-ms`) quand MariaDB cessait de répondre. Dump de threads : `HikariDataSource.close()` → `Connection.abort()` de MariaDB Connector/J attend le verrou du thread SQL bloqué en lecture. Correction : fermeture du pool dans un thread dédié, attente de 5 s maximum. Mesures : requête bloquée 2,0 s, MariaDB muet 7,0 s.
- Tests ajoutés : 1 unitaire (pool impossible à fermer), 2 d'intégration (requête bloquée, MariaDB muet). Totaux : 126 unitaires, 21 d'intégration. Scénario Paper réel rejoué.
- Aucun conflit avec `develop` (`70bcd3e`, base de la branche).

### Vérifications finales (avant fusion)

Vérification locale sur MariaDB réelle, avec un test temporaire non commité (MariaDB muet pendant une opération, puis seconde instance sur la même base) :
- juste après l'arrêt (7,0 s) : restent `StealASpawner-DB-2` et `StealASpawner-DB-Close`, tous deux démons, qui n'empêchent pas l'arrêt de la JVM ;
- libération complète environ 30 s après le début de la lecture bloquée (`socket-timeout-ms`), puis plus aucun thread ;
- l'opération interrompue se termine en `FAILED` (`CONNECTION_FAILED`), jamais en succès ;
- une seconde instance démarrée pendant la libération est `READY`, lit et écrit normalement, sans avertissement.

Aucun défaut de code. Documentation précisée : délai d'arrêt du plugin et délai de libération complète (GitBook, *Database Status*).

---

## 2026-11-28 — Phase 1.4 : architecture des services

**Branche :** `feature/phase-1.4-services` (depuis `develop`, `e34bdc5`)

### Préparation

- Build de référence : 126 tests unitaires, 21 tests d'intégration (MariaDB 11.8.10 locale), 0 échec, 0 ignoré.
- Statut de la phase 1.3 actualisé (validée, PR #5) ; résultats historiques conservés.

### Réalisé

- `core.service` (registre typé), `core.lifecycle` (cycle de vie, disponibilité, niveaux de préparation), `core.execution` (TaskScope, ServerThreadExecutor), `core.result` (conventions de résultat) ; `database.OperationFailures`, `database.DatabaseAvailability`.
- Plugin assemblé autour du cycle de vie (`configuration` → `database` → `tasks`).
- Décisions : pas de bus d'événements (aucun producteur ni consommateur), pas d'exécuteur asynchrone non SQL (aucun besoin), pas de cache, pas de migration, aucune dépendance ajoutée.
- Conventions documentées dans ARCHITECTURE.md : frontières des modules, contrats de threading, erreurs, disponibilité, caches, identifiants, intégrité et idempotence, rechargement, arrêt.

### Défauts trouvés et corrigés

- **Cycle de packages `config` ↔ `logging`** (hérité de la phase 1.2), mis en évidence par l'analyse des imports : `LogLevel` déplacé dans `logging` ; `PackageDependencyTest` empêche sa réapparition.
- **Surveillance MariaDB** (révélé par le nouveau test d'intégration du cycle de vie) : une connexion invalide après une coupure était remise dans le pool, si bien que la première vérification suivant le retour de MariaDB échouait à tort. Elle est désormais évincée et la vérification retentée une fois.
- `OperationFailures` placé d'abord dans `core.result` aurait créé une dépendance `core` → `database` : déplacé dans `database`.
- Conflit de nom entre le composant `value()` du record `Success` et une méthode par défaut : méthode renommée `successValue()`.

### Vérifications

- `./gradlew clean build` : 196 tests unitaires, 0 échec, 0 ignoré ; `checkDocs` OK (26 pages GitBook).
- `./gradlew integrationTest` (MariaDB 11.8.10 locale) : 23 exécutés, 0 ignoré, 0 échec.
- Paper 1.21.11 réel : 5 scénarios (désactivée, disponible avec reload et statut, mauvais mot de passe, injoignable, redémarrage + coupure + rétablissement + arrêt), ordre des services et niveaux de disponibilité visibles dans les logs, aucun mot de passe dans les logs.
