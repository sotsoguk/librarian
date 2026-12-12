package db

import (
	"database/sql"
	"fmt"
	"os"
	"path/filepath"

	_ "modernc.org/sqlite"
)

func Open(dbPath string) (*sql.DB, error) {
	if err := os.MkdirAll(filepath.Dir(dbPath), 0o750); err != nil {
		return nil, fmt.Errorf("create db dir: %w", err)
	}

	dsn := fmt.Sprintf("file:%s?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=foreign_keys(ON)&_pragma=synchronous(NORMAL)", dbPath)
	database, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}

	// SQLite works best with a single writer connection in Go.
	database.SetMaxOpenConns(1)

	if err := database.Ping(); err != nil {
		_ = database.Close()
		return nil, fmt.Errorf("ping sqlite: %w", err)
	}

	if err := migrate(database); err != nil {
		_ = database.Close()
		return nil, fmt.Errorf("migrate sqlite: %w", err)
	}

	return database, nil
}

func migrate(database *sql.DB) error {
	schema := `
CREATE TABLE IF NOT EXISTS users (
	id TEXT PRIMARY KEY,
	username TEXT NOT NULL UNIQUE COLLATE NOCASE,
	display_name TEXT NOT NULL,
	password_hash TEXT NOT NULL,
	is_admin INTEGER NOT NULL DEFAULT 0,
	created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS sessions (
	id TEXT PRIMARY KEY,
	user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	token_hash TEXT NOT NULL UNIQUE,
	device_name TEXT NOT NULL DEFAULT '',
	expires_at TEXT NOT NULL,
	created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_user_id ON sessions(user_id);
CREATE INDEX IF NOT EXISTS idx_sessions_expires_at ON sessions(expires_at);

CREATE TABLE IF NOT EXISTS locations (
	id TEXT PRIMARY KEY,
	name TEXT NOT NULL UNIQUE COLLATE NOCASE,
	description TEXT NOT NULL DEFAULT '',
	created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS media_items (
	id TEXT PRIMARY KEY,
	media_type TEXT NOT NULL DEFAULT 'book' CHECK(media_type IN ('book', 'vinyl')),
	title TEXT NOT NULL,
	subtitle TEXT NOT NULL DEFAULT '',
	barcode TEXT NOT NULL DEFAULT '',
	cover_filename TEXT NOT NULL DEFAULT '',
	location_id TEXT REFERENCES locations(id) ON DELETE SET NULL,
	owner_id TEXT REFERENCES users(id) ON DELETE SET NULL,
	status TEXT NOT NULL DEFAULT 'owned' CHECK(status IN ('owned', 'wishlist', 'lent', 'sold')),
	lent_to TEXT NOT NULL DEFAULT '',
	lent_at TEXT NOT NULL DEFAULT '',
	notes TEXT NOT NULL DEFAULT '',
	created_by TEXT REFERENCES users(id) ON DELETE SET NULL,
	created_at TEXT NOT NULL,
	updated_at TEXT NOT NULL,
	deleted_at TEXT
);
CREATE INDEX IF NOT EXISTS idx_media_items_barcode ON media_items(barcode);
CREATE INDEX IF NOT EXISTS idx_media_items_type ON media_items(media_type);
CREATE INDEX IF NOT EXISTS idx_media_items_owner ON media_items(owner_id);
CREATE INDEX IF NOT EXISTS idx_media_items_location ON media_items(location_id);
CREATE INDEX IF NOT EXISTS idx_media_items_updated ON media_items(updated_at);

CREATE TABLE IF NOT EXISTS book_details (
	media_item_id TEXT PRIMARY KEY REFERENCES media_items(id) ON DELETE CASCADE,
	authors_json TEXT NOT NULL DEFAULT '[]',
	isbn10 TEXT NOT NULL DEFAULT '',
	isbn13 TEXT NOT NULL DEFAULT '',
	publisher TEXT NOT NULL DEFAULT '',
	published_year INTEGER NOT NULL DEFAULT 0,
	page_count INTEGER NOT NULL DEFAULT 0,
	language TEXT NOT NULL DEFAULT '',
	series_name TEXT NOT NULL DEFAULT '',
	series_index TEXT NOT NULL DEFAULT '',
	description TEXT NOT NULL DEFAULT '',
	genre TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS idx_book_details_isbn13 ON book_details(isbn13);
CREATE INDEX IF NOT EXISTS idx_book_details_isbn10 ON book_details(isbn10);

-- Prepared for Phase 4 (Vinyl support)
CREATE TABLE IF NOT EXISTS vinyl_details (
	media_item_id TEXT PRIMARY KEY REFERENCES media_items(id) ON DELETE CASCADE,
	artist TEXT NOT NULL DEFAULT '',
	label TEXT NOT NULL DEFAULT '',
	catalog_number TEXT NOT NULL DEFAULT '',
	release_year INTEGER NOT NULL DEFAULT 0,
	format TEXT NOT NULL DEFAULT 'LP',
	rpm INTEGER NOT NULL DEFAULT 33,
	discogs_id TEXT NOT NULL DEFAULT '',
	tracklist_json TEXT NOT NULL DEFAULT '[]'
);

CREATE TABLE IF NOT EXISTS tags (
	id TEXT PRIMARY KEY,
	name TEXT NOT NULL UNIQUE COLLATE NOCASE
);

CREATE TABLE IF NOT EXISTS media_tags (
	media_item_id TEXT NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
	tag_id TEXT NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
	PRIMARY KEY (media_item_id, tag_id)
);

CREATE TABLE IF NOT EXISTS authors (
	id TEXT PRIMARY KEY,
	name TEXT NOT NULL UNIQUE COLLATE NOCASE,
	created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS media_authors (
	media_item_id TEXT NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
	author_id TEXT NOT NULL REFERENCES authors(id) ON DELETE CASCADE,
	position INTEGER NOT NULL DEFAULT 0,
	PRIMARY KEY (media_item_id, author_id)
);
CREATE INDEX IF NOT EXISTS idx_media_authors_author ON media_authors(author_id);

CREATE TABLE IF NOT EXISTS user_item_states (
	user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	media_item_id TEXT NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
	progress_status TEXT NOT NULL DEFAULT 'unread' CHECK(progress_status IN ('unread', 'reading', 'finished', 'abandoned')),
	rating INTEGER NOT NULL DEFAULT 0 CHECK(rating >= 0 AND rating <= 5),
	personal_notes TEXT NOT NULL DEFAULT '',
	updated_at TEXT NOT NULL,
	PRIMARY KEY (user_id, media_item_id)
);

CREATE VIRTUAL TABLE IF NOT EXISTS media_fts USING fts5(
	media_item_id UNINDEXED,
	title,
	subtitle,
	authors,
	series_name,
	publisher,
	barcode,
	notes,
	tags
);
`
	_, err := database.Exec(schema)
	return err
}
