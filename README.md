# MediQ Backend

Spring Boot backend (modular monolith) of **MediQ**, a medical Q&A social network built for the SE214 course (Team 12). Requirements and design live in the `MediQ-Docs` repository; this repository holds the service, its Docker setup and the team rules.

## Quick start

**Prerequisites:** Java 21 and Docker with Compose v2. Maven is not needed, the wrapper is included.

1. Create your local settings. `.env` is git-ignored and is read by both Docker Compose and the Spring Boot app.

   Linux:
   ```bash
   cp .env.example .env
   ```

   Windows PowerShell:
   ```ps1
   Copy-Item .env.example .env
   ```

2. Start PostgreSQL, Redis, MinIO and Mailpit, and wait until they are healthy:

   ```bash
   docker compose up -d --wait
   ```

3. Run the application on port 8080:

   Linux:
   ```bash
   ./mvnw spring-boot:run
   ```

   Windows PowerShell:
   ```ps1
   .\mvnw.cmd spring-boot:run
   ```

4. Run everything CI runs (tests use the real services from step 2):

   ```bash
   ./mvnw -B -ntp verify
   ```

5. Stop the services when you are done: `docker compose down` (add `-v` to also delete their data).

On startup the app applies the Flyway migrations in `src/main/resources/db/migration` and creates the MinIO buckets `mediq-public` and `mediq-private`, so **all four services must be running before the app starts**.

## Local services

| Service | Host port | Open it at | Used for |
| :--- | :---: | :--- | :--- |
| PostgreSQL 16 | 5432 | | Main database |
| Redis 7 | 6379 | | Token revocation and short-lived challenges |
| MinIO | 9000 / 9001 | http://localhost:9001 (login: `MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD` in `.env`) | Image and license storage |
| Mailpit | 1025 / 8025 | http://localhost:8025 | Catches the emails the app sends |

Redis is capped at 64 MB with `noeviction`, so it never silently drops a revoked-token key.

**A port is already in use?** Change the matching `*_PORT` variable in `.env` and run `docker compose up -d --wait` again. The app reads the same file, so it follows the new PostgreSQL and MinIO ports.

## Demo accounts

By default the app has no accounts. To get three sample accounts for local work, run with the `dev` profile.

   Linux:
   ```bash
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
   ```

   Windows PowerShell:
   ```ps1
   .\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=dev
   ```

Details and the warning against using it in production are in `.env.example`.

## Production stack

`docker-compose.prod.yml` runs Nginx, the frontend, the backend, PostgreSQL, Redis and MinIO; only Nginx is published. Steps (TLS certificate, environment) are in `MediQ-Docs/Architecture-And-Database-Design/01-Architecture/Deployment-And-Environments.md`, section 3.

### Create the admin account

Production starts with no accounts and nothing creates the admin for you. Do this once, after the stack is up. Only one `ADMIN` can exist.

1. Generate a TOTP secret, put it in `.env` as `MEDIQ_ADMIN_TOTP_SECRET` (never keep the value from `.env.example`, it is public) and add it to your authenticator app (manual entry, time-based):
   ```bash
   docker run --rm alpine sh -c "head -c 20 /dev/urandom | base32"
   ```
2. Hash the admin password. The command asks for it twice; copy the part after `admin:` (it starts with `$2y$12$`):
   ```bash
   docker run --rm -it httpd:2.4-alpine htpasswd -nBC 12 admin
   ```
3. Open `psql` in the database container:
   ```bash
   docker compose -f docker-compose.prod.yml exec postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
   ```
4. Run the insert **inside `psql`** (a shell would mangle the `$` signs in the hash), with your own email (lowercase) and hash, then leave with `\q`:
   ```sql
   INSERT INTO accounts (email, username, display_name, password_hash, role, status, email_verified)
   VALUES ('admin@your-domain.com', 'admin', 'MediQ Admin', '<bcrypt hash>', 'ADMIN', 'ACTIVE', true);
   ```
5. Recreate the backend right away. It reads the new `.env` and turns on 2FA for the admin; until then the account is protected by the password only.
   ```bash
   docker compose -f docker-compose.prod.yml up -d --force-recreate backend
   ```
6. Sign in with the email, the password and the code from the authenticator app.

## Troubleshooting

| Symptom | Cause and fix |
| :--- | :--- |
| `POSTGRES_PORT is not set (copy .env.example to .env)` | `.env` is missing: do step 1 |
| App fails at startup with a MinIO or PostgreSQL connection error | The services are not running or not healthy: `docker compose ps`, then `docker compose up -d --wait` |
| `port is already allocated` | See the port tip above |

## Where to read next

| File | What it covers |
| :--- | :--- |
| `CONTRIBUTING.md` | Branches, commit and PR rules |
| `AGENTS.md` | Tech stack, principles, commands (also for AI assistants) |
| `FOLDER_STRUCTURE.md` | Package layout and module dependency rule |
| `ERROR_CODES.md` | Error format and every error code |
| `agent-docs/code_conventions.md` | Layering, naming, DTO, transaction and security rules |
| `agent-docs/testing.md` | Test types and commands |
