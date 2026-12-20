"""Consistent online backup: `docker compose exec api python -m app.backup /data/backup.db`."""
import os
import sys

from .db import Database

if __name__ == "__main__":
    dest = sys.argv[1] if len(sys.argv) > 1 else "/data/backup.db"
    Database(os.environ.get("DB_PATH", "/data/pottytrainer.db")).backup(dest)
    print(f"Backed up to {dest}")
