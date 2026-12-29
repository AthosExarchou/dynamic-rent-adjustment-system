#!/bin/bash
# =============================================================================
# PostgreSQL Database Backup Script for DRAS
# =============================================================================
# Run this on the Oracle VM host to take a backup of the production database.
# Ensure the backup directory exists first: sudo mkdir -p /opt/dras/backups
#
# Usage:
#   bash backup-db.sh
# =============================================================================

BACKUP_DIR="/opt/dras/backups"
TIMESTAMP=$(date +"%Y%m%d_%H%M%S")
BACKUP_FILE="${BACKUP_DIR}/dras_db_backup_${TIMESTAMP}.sql"
CONTAINER_NAME="dras-db-1"

if [ ! -d "$BACKUP_DIR" ]; then
    echo "Creating backup directory at $BACKUP_DIR..."
    sudo mkdir -p "$BACKUP_DIR"
    sudo chown $USER:$USER "$BACKUP_DIR"
fi

echo "Starting backup of the database in container '${CONTAINER_NAME}'..."

# Run pg_dump and redirect output to the host file system directly
docker exec "$CONTAINER_NAME" sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$BACKUP_FILE"

if [ $? -eq 0 ]; then
    echo "Backup successful! Saved to: $BACKUP_FILE"

    # Keep only the last 7 backups to save space
    ls -tp "${BACKUP_DIR}"/dras_db_backup_*.sql | grep -v '/$' | tail -n +8 | xargs -I {} rm -- {} 2>/dev/null
else
    echo "Error: pg_dump failed. Check container name and database settings."
    rm -f "$BACKUP_FILE"
    exit 1
fi
