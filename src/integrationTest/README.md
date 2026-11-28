# Tests d'intégration MariaDB

Ces tests valident l'infrastructure de base de données contre une **vraie** instance MariaDB : connexion JDBC, HikariCP, Flyway, requêtes préparées, transactions, rollbacks, persistance après redémarrage, perte et reprise de connexion. Ils n'utilisent jamais H2 ni une base de production.

```bash
./gradlew integrationTest
```

La tâche échoue si aucun test n'est exécuté ou si un test est ignoré : un test sauté n'est jamais compté comme réussi.

## Source de la base

### Testcontainers (par défaut, CI)

Nécessite Docker. Une instance jetable est démarrée automatiquement.

| Variable | Défaut | Rôle |
|---|---|---|
| `SAS_IT_MARIADB_IMAGE` | `mariadb:11.8.10` | Image Docker (version explicite) |

La CI GitHub Actions exécute les tests sur `mariadb:11.8.10` et `mariadb:10.11.20`.

### Serveur externe (poste sans Docker)

Utiliser **uniquement un serveur jetable** : chaque test crée sa propre base `sas_it_*` et son propre compte.

| Variable | Rôle |
|---|---|
| `SAS_IT_MARIADB_HOST` | Hôte du serveur (active ce mode) |
| `SAS_IT_MARIADB_PORT` | Port (défaut 3306) |
| `SAS_IT_MARIADB_ADMIN_USER` | Compte autorisé à créer bases et utilisateurs |
| `SAS_IT_MARIADB_ADMIN_PASSWORD` | Son mot de passe |

Exemple avec une MariaDB portable sur le port 3307 :

```bash
SAS_IT_MARIADB_HOST=127.0.0.1 SAS_IT_MARIADB_PORT=3307 \
SAS_IT_MARIADB_ADMIN_USER=root SAS_IT_MARIADB_ADMIN_PASSWORD='...' \
./gradlew integrationTest
```

## Contenu

| Classe | Couverture |
|---|---|
| `DatabaseIntegrationTest` | Démarrage complet, requêtes préparées, commit, rollback, écritures concurrentes, persistance après redémarrage, mauvais mot de passe, serveur injoignable, perte et reprise de connexion (proxy TCP), restitution des connexions, arrêt, TLS |
| `MigrationIntegrationTest` | Première installation, second démarrage, migration modifiée, migration échouée (commit implicite des DDL), migration plus récente que le plugin, schéma inconnu non adopté, `clean` impossible |
| `it/MariaDbTestServer` | Démarrage Testcontainers ou connexion au serveur externe, base et compte dédiés par test |
| `it/TcpProxy` | Coupure et rétablissement réseau déterministes |

Les migrations de test (`src/integrationTest/resources/db/it-*`) ne sont jamais embarquées dans le plugin.
