package media

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/google/uuid"
)

var (
	ErrNotFound     = errors.New("item not found")
	ErrInvalidInput = errors.New("invalid input")
)

type Repository struct {
	db     *sql.DB
	covers *CoverStore
}

func NewRepository(database *sql.DB, covers *CoverStore) *Repository {
	return &Repository{db: database, covers: covers}
}

func (r *Repository) Covers() *CoverStore {
	return r.covers
}

func (r *Repository) CreateItem(ctx context.Context, userID string, in CreateItemInput) (*MediaItem, error) {
	in.Title = strings.TrimSpace(in.Title)
	if in.Title == "" {
		return nil, fmt.Errorf("%w: title is required", ErrInvalidInput)
	}
	if in.MediaType == "" {
		in.MediaType = "book"
	}
	if in.MediaType != "book" && in.MediaType != "vinyl" {
		return nil, fmt.Errorf("%w: invalid media_type", ErrInvalidInput)
	}
	if in.Status == "" {
		in.Status = "owned"
	}
	if !isValidStatus(in.Status) {
		return nil, fmt.Errorf("%w: invalid status", ErrInvalidInput)
	}

	barcode := normalizeBarcode(in.Barcode)
	if barcode == "" && in.Book != nil {
		if in.Book.ISBN13 != "" {
			barcode = normalizeBarcode(in.Book.ISBN13)
		} else if in.Book.ISBN10 != "" {
			barcode = normalizeBarcode(in.Book.ISBN10)
		}
	}

	var coverFilename string
	if saved, err := r.covers.FetchAutoCover(ctx, in.CoverURL, barcode); err == nil {
		coverFilename = saved
	}

	now := time.Now().UTC().Format(time.RFC3339)
	id := uuid.NewString()

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()

	_, err = tx.ExecContext(ctx, `
		INSERT INTO media_items (
			id, media_type, title, subtitle, barcode, cover_filename,
			location_id, owner_id, status, lent_to, lent_at, notes,
			created_by, created_at, updated_at
		) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
	`, id, in.MediaType, in.Title, strings.TrimSpace(in.Subtitle), barcode, coverFilename,
		nullStrPtr(in.LocationID), nullStrPtr(in.OwnerID), in.Status,
		strings.TrimSpace(in.LentTo), strings.TrimSpace(in.LentAt), strings.TrimSpace(in.Notes),
		userID, now, now)
	if err != nil {
		return nil, err
	}

	book := in.Book
	if in.MediaType == "book" {
		if book == nil {
			book = &BookDetails{}
		}
		if book.Authors == nil {
			book.Authors = []string{}
		}
		authorsJSON, _ := json.Marshal(book.Authors)
		_, err = tx.ExecContext(ctx, `
			INSERT INTO book_details (
				media_item_id, authors_json, isbn10, isbn13, publisher,
				published_year, page_count, language, series_name, series_index,
				description, genre
			) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
		`, id, string(authorsJSON), normalizeBarcode(book.ISBN10), normalizeBarcode(book.ISBN13),
			strings.TrimSpace(book.Publisher), book.PublishedYear, book.PageCount,
			strings.TrimSpace(book.Language), strings.TrimSpace(book.SeriesName),
			strings.TrimSpace(book.SeriesIndex), strings.TrimSpace(book.Description),
			strings.TrimSpace(book.Genre))
		if err != nil {
			return nil, err
		}
		cleanAuthors, err := replaceAuthorsTx(ctx, tx, id, book.Authors)
		if err != nil {
			return nil, err
		}
		book.Authors = cleanAuthors
	}

	cleanTags, err := replaceTagsTx(ctx, tx, id, in.Tags)
	if err != nil {
		return nil, err
	}

	if err := upsertFTSTx(ctx, tx, id, in.Title, in.Subtitle, book, barcode, in.Notes, cleanTags); err != nil {
		return nil, err
	}

	if err := tx.Commit(); err != nil {
		return nil, err
	}

	return r.GetItem(ctx, id, userID)
}

func (r *Repository) UpdateItem(ctx context.Context, id, userID string, in CreateItemInput) (*MediaItem, error) {
	existing, err := r.GetItem(ctx, id, userID)
	if err != nil {
		return nil, err
	}

	in.Title = strings.TrimSpace(in.Title)
	if in.Title == "" {
		return nil, fmt.Errorf("%w: title is required", ErrInvalidInput)
	}
	if in.Status == "" {
		in.Status = existing.Status
	}
	if !isValidStatus(in.Status) {
		return nil, fmt.Errorf("%w: invalid status", ErrInvalidInput)
	}

	now := time.Now().UTC().Format(time.RFC3339)
	barcode := normalizeBarcode(in.Barcode)

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()

	_, err = tx.ExecContext(ctx, `
		UPDATE media_items
		SET title = ?, subtitle = ?, barcode = ?, location_id = ?, owner_id = ?,
		    status = ?, lent_to = ?, lent_at = ?, notes = ?, updated_at = ?
		WHERE id = ? AND deleted_at IS NULL
	`, in.Title, strings.TrimSpace(in.Subtitle), barcode,
		nullStrPtr(in.LocationID), nullStrPtr(in.OwnerID), in.Status,
		strings.TrimSpace(in.LentTo), strings.TrimSpace(in.LentAt), strings.TrimSpace(in.Notes),
		now, id)
	if err != nil {
		return nil, err
	}

	book := in.Book
	if existing.MediaType == "book" && book != nil {
		if book.Authors == nil {
			book.Authors = []string{}
		}
		authorsJSON, _ := json.Marshal(book.Authors)
		_, err = tx.ExecContext(ctx, `
			INSERT INTO book_details (
				media_item_id, authors_json, isbn10, isbn13, publisher,
				published_year, page_count, language, series_name, series_index,
				description, genre
			) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
			ON CONFLICT(media_item_id) DO UPDATE SET
				authors_json = excluded.authors_json,
				isbn10 = excluded.isbn10,
				isbn13 = excluded.isbn13,
				publisher = excluded.publisher,
				published_year = excluded.published_year,
				page_count = excluded.page_count,
				language = excluded.language,
				series_name = excluded.series_name,
				series_index = excluded.series_index,
				description = excluded.description,
				genre = excluded.genre
		`, id, string(authorsJSON), normalizeBarcode(book.ISBN10), normalizeBarcode(book.ISBN13),
			strings.TrimSpace(book.Publisher), book.PublishedYear, book.PageCount,
			strings.TrimSpace(book.Language), strings.TrimSpace(book.SeriesName),
			strings.TrimSpace(book.SeriesIndex), strings.TrimSpace(book.Description),
			strings.TrimSpace(book.Genre))
		if err != nil {
			return nil, err
		}
		cleanAuthors, err := replaceAuthorsTx(ctx, tx, id, book.Authors)
		if err != nil {
			return nil, err
		}
		book.Authors = cleanAuthors
	}

	cleanTags, err := replaceTagsTx(ctx, tx, id, in.Tags)
	if err != nil {
		return nil, err
	}

	if book == nil {
		book = existing.Book
	}
	if err := upsertFTSTx(ctx, tx, id, in.Title, in.Subtitle, book, barcode, in.Notes, cleanTags); err != nil {
		return nil, err
	}

	if err := tx.Commit(); err != nil {
		return nil, err
	}

	if existing.CoverFilename == "" && (barcode != "" || strings.HasPrefix(in.CoverURL, "http")) {
		if saved, err := r.covers.FetchAutoCover(ctx, in.CoverURL, barcode); err == nil && saved != "" {
			_ = r.SetCoverFilename(ctx, id, saved)
		}
	}

	return r.GetItem(ctx, id, userID)
}

func (r *Repository) SetCoverFilename(ctx context.Context, id, filename string) error {
	var oldFilename string
	err := r.db.QueryRowContext(ctx, `SELECT cover_filename FROM media_items WHERE id = ? AND deleted_at IS NULL`, id).Scan(&oldFilename)
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		return err
	}

	now := time.Now().UTC().Format(time.RFC3339)
	_, err = r.db.ExecContext(ctx, `UPDATE media_items SET cover_filename = ?, updated_at = ? WHERE id = ?`, filename, now, id)
	if err != nil {
		return err
	}
	if oldFilename != "" && oldFilename != filename {
		r.covers.Delete(oldFilename)
	}
	return nil
}

func (r *Repository) DeleteItem(ctx context.Context, id string) error {
	var coverFilename string
	err := r.db.QueryRowContext(ctx, `SELECT cover_filename FROM media_items WHERE id = ? AND deleted_at IS NULL`, id).Scan(&coverFilename)
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		return err
	}

	now := time.Now().UTC().Format(time.RFC3339)
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()

	_, err = tx.ExecContext(ctx, `UPDATE media_items SET deleted_at = ?, updated_at = ? WHERE id = ?`, now, now, id)
	if err != nil {
		return err
	}
	_, err = tx.ExecContext(ctx, `DELETE FROM media_fts WHERE media_item_id = ?`, id)
	if err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}

	r.covers.Delete(coverFilename)
	return nil
}

func (r *Repository) UpsertUserState(ctx context.Context, userID, itemID string, st UserItemState) (*UserItemState, error) {
	if st.ProgressStatus == "" {
		st.ProgressStatus = "unread"
	}
	switch st.ProgressStatus {
	case "unread", "reading", "finished", "abandoned":
	default:
		return nil, fmt.Errorf("%w: invalid progress_status", ErrInvalidInput)
	}
	if st.Rating < 0 || st.Rating > 5 {
		return nil, fmt.Errorf("%w: rating must be 0..5", ErrInvalidInput)
	}

	var exists int
	if err := r.db.QueryRowContext(ctx, `SELECT 1 FROM media_items WHERE id = ? AND deleted_at IS NULL`, itemID).Scan(&exists); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, err
	}

	now := time.Now().UTC().Format(time.RFC3339)
	st.UpdatedAt = now
	st.PersonalNotes = strings.TrimSpace(st.PersonalNotes)

	_, err := r.db.ExecContext(ctx, `
		INSERT INTO user_item_states (user_id, media_item_id, progress_status, rating, personal_notes, updated_at)
		VALUES (?, ?, ?, ?, ?, ?)
		ON CONFLICT(user_id, media_item_id) DO UPDATE SET
			progress_status = excluded.progress_status,
			rating = excluded.rating,
			personal_notes = excluded.personal_notes,
			updated_at = excluded.updated_at
	`, userID, itemID, st.ProgressStatus, st.Rating, st.PersonalNotes, now)
	if err != nil {
		return nil, err
	}
	_, _ = r.db.ExecContext(ctx, `UPDATE media_items SET updated_at = ? WHERE id = ?`, now, itemID)
	return &st, nil
}

func (r *Repository) GetItem(ctx context.Context, id, userID string) (*MediaItem, error) {
	items, err := r.queryItems(ctx, userID, "m.id = ? AND m.deleted_at IS NULL", []any{id}, "m.updated_at DESC", 1, 0)
	if err != nil {
		return nil, err
	}
	if len(items) == 0 {
		return nil, ErrNotFound
	}
	return &items[0], nil
}

func (r *Repository) FindByBarcode(ctx context.Context, barcode, userID string) ([]MediaItem, error) {
	norm := normalizeBarcode(barcode)
	if norm == "" {
		return []MediaItem{}, nil
	}
	where := `m.deleted_at IS NULL AND (m.barcode = ? OR b.isbn13 = ? OR b.isbn10 = ?)`
	return r.queryItems(ctx, userID, where, []any{norm, norm, norm}, "m.created_at DESC", 20, 0)
}

func (r *Repository) ListItems(ctx context.Context, userID string, f ListFilter) ([]MediaItem, error) {
	clauses := []string{"m.deleted_at IS NULL"}
	args := []any{}

	if q := strings.TrimSpace(f.Query); q != "" {
		ftsQuery := buildFTSQuery(q)
		if ftsQuery != "" {
			clauses = append(clauses, "m.id IN (SELECT media_item_id FROM media_fts WHERE media_fts MATCH ?)")
			args = append(args, ftsQuery)
		}
	}
	if f.MediaType != "" {
		clauses = append(clauses, "m.media_type = ?")
		args = append(args, f.MediaType)
	}
	if f.OwnerID == "shared" {
		clauses = append(clauses, "m.owner_id IS NULL")
	} else if f.OwnerID != "" {
		clauses = append(clauses, "m.owner_id = ?")
		args = append(args, f.OwnerID)
	}
	if f.LocationID != "" {
		clauses = append(clauses, "m.location_id = ?")
		args = append(args, f.LocationID)
	}
	if f.Status != "" {
		clauses = append(clauses, "m.status = ?")
		args = append(args, f.Status)
	}
	if f.Barcode != "" {
		norm := normalizeBarcode(f.Barcode)
		clauses = append(clauses, "(m.barcode = ? OR b.isbn13 = ? OR b.isbn10 = ?)")
		args = append(args, norm, norm, norm)
	}
	if f.Tag != "" {
		clauses = append(clauses, `m.id IN (SELECT mt.media_item_id FROM media_tags mt JOIN tags t ON t.id = mt.tag_id WHERE t.name = ? COLLATE NOCASE)`)
		args = append(args, strings.TrimSpace(f.Tag))
	}
	if f.Author != "" {
		clauses = append(clauses, `m.id IN (SELECT ma.media_item_id FROM media_authors ma JOIN authors a ON a.id = ma.author_id WHERE a.name = ? COLLATE NOCASE)`)
		args = append(args, strings.TrimSpace(f.Author))
	}
	if f.ProgressStatus != "" {
		if f.ProgressStatus == "unread" {
			clauses = append(clauses, "(us.progress_status IS NULL OR us.progress_status = 'unread')")
		} else {
			clauses = append(clauses, "us.progress_status = ?")
			args = append(args, f.ProgressStatus)
		}
	}

	orderBy := "m.updated_at DESC"
	switch f.SortBy {
	case "title_asc":
		orderBy = "m.title COLLATE NOCASE ASC"
	case "year_desc":
		orderBy = "COALESCE(b.published_year, 0) DESC, m.title COLLATE NOCASE ASC"
	case "created_desc":
		orderBy = "m.created_at DESC"
	}

	limit := f.Limit
	if limit <= 0 || limit > 500 {
		limit = 200
	}
	offset := f.Offset
	if offset < 0 {
		offset = 0
	}

	return r.queryItems(ctx, userID, strings.Join(clauses, " AND "), args, orderBy, limit, offset)
}

func (r *Repository) SyncSince(ctx context.Context, userID, since string) (*SyncResponse, error) {
	serverTime := time.Now().UTC().Format(time.RFC3339)

	var items []MediaItem
	var deletedIDs []string
	var err error

	if since == "" {
		items, err = r.queryItems(ctx, userID, "m.deleted_at IS NULL", nil, "m.updated_at DESC", 10000, 0)
		if err != nil {
			return nil, err
		}
		deletedIDs = []string{}
	} else {
		items, err = r.queryItems(ctx, userID, "m.deleted_at IS NULL AND m.updated_at >= ?", []any{since}, "m.updated_at DESC", 10000, 0)
		if err != nil {
			return nil, err
		}
		rows, err := r.db.QueryContext(ctx, `SELECT id FROM media_items WHERE deleted_at IS NOT NULL AND updated_at >= ?`, since)
		if err != nil {
			return nil, err
		}
		defer rows.Close()
		deletedIDs = []string{}
		for rows.Next() {
			var id string
			if err := rows.Scan(&id); err != nil {
				return nil, err
			}
			deletedIDs = append(deletedIDs, id)
		}
	}

	locations, err := r.ListLocations(ctx)
	if err != nil {
		return nil, err
	}
	tags, err := r.ListTags(ctx)
	if err != nil {
		return nil, err
	}
	authors, err := r.ListAuthors(ctx)
	if err != nil {
		return nil, err
	}

	return &SyncResponse{
		ServerTime: serverTime,
		Items:      items,
		DeletedIDs: deletedIDs,
		Locations:  locations,
		Tags:       tags,
		Authors:    authors,
	}, nil
}

func (r *Repository) queryItems(ctx context.Context, userID, whereClause string, whereArgs []any, orderBy string, limit, offset int) ([]MediaItem, error) {
	query := fmt.Sprintf(`
		SELECT
			m.id, m.media_type, m.title, m.subtitle, m.barcode, m.cover_filename,
			m.location_id, COALESCE(l.name, ''),
			m.owner_id, COALESCE(u.display_name, ''),
			m.status, m.lent_to, m.lent_at, m.notes,
			m.created_by, m.created_at, m.updated_at,
			b.authors_json, b.isbn10, b.isbn13, b.publisher, b.published_year,
			b.page_count, b.language, b.series_name, b.series_index, b.description, b.genre,
			us.progress_status, us.rating, us.personal_notes, us.updated_at
		FROM media_items m
		LEFT JOIN locations l ON l.id = m.location_id
		LEFT JOIN users u ON u.id = m.owner_id
		LEFT JOIN book_details b ON b.media_item_id = m.id
		LEFT JOIN user_item_states us ON us.media_item_id = m.id AND us.user_id = ?
		WHERE %s
		ORDER BY %s
		LIMIT ? OFFSET ?
	`, whereClause, orderBy)

	args := make([]any, 0, len(whereArgs)+3)
	args = append(args, userID)
	args = append(args, whereArgs...)
	args = append(args, limit, offset)

	rows, err := r.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	items := make([]MediaItem, 0)
	itemIdx := make(map[string]int)

	for rows.Next() {
		var it MediaItem
		var locID, ownerID, createdBy sql.NullString
		var authorsJSON, isbn10, isbn13, publisher, lang, seriesName, seriesIdx, desc, genre sql.NullString
		var pubYear, pageCount sql.NullInt64
		var progStatus, personalNotes, stateUpdated sql.NullString
		var rating sql.NullInt64

		err := rows.Scan(
			&it.ID, &it.MediaType, &it.Title, &it.Subtitle, &it.Barcode, &it.CoverFilename,
			&locID, &it.LocationName,
			&ownerID, &it.OwnerName,
			&it.Status, &it.LentTo, &it.LentAt, &it.Notes,
			&createdBy, &it.CreatedAt, &it.UpdatedAt,
			&authorsJSON, &isbn10, &isbn13, &publisher, &pubYear,
			&pageCount, &lang, &seriesName, &seriesIdx, &desc, &genre,
			&progStatus, &rating, &personalNotes, &stateUpdated,
		)
		if err != nil {
			return nil, err
		}

		if locID.Valid {
			v := locID.String
			it.LocationID = &v
		}
		if ownerID.Valid {
			v := ownerID.String
			it.OwnerID = &v
		}
		if createdBy.Valid {
			v := createdBy.String
			it.CreatedBy = &v
		}
		if it.CoverFilename != "" {
			it.CoverURL = "/api/v1/covers/" + it.CoverFilename
		}
		it.Tags = []string{}

		if it.MediaType == "book" {
			authors := []string{}
			if authorsJSON.Valid && authorsJSON.String != "" {
				_ = json.Unmarshal([]byte(authorsJSON.String), &authors)
			}
			it.Book = &BookDetails{
				Authors:       authors,
				ISBN10:        isbn10.String,
				ISBN13:        isbn13.String,
				Publisher:     publisher.String,
				PublishedYear: int(pubYear.Int64),
				PageCount:     int(pageCount.Int64),
				Language:      lang.String,
				SeriesName:    seriesName.String,
				SeriesIndex:   seriesIdx.String,
				Description:   desc.String,
				Genre:         genre.String,
			}
		}

		if progStatus.Valid {
			it.MyState = &UserItemState{
				ProgressStatus: progStatus.String,
				Rating:         int(rating.Int64),
				PersonalNotes:  personalNotes.String,
				UpdatedAt:      stateUpdated.String,
			}
		} else {
			it.MyState = &UserItemState{ProgressStatus: "unread"}
		}

		itemIdx[it.ID] = len(items)
		items = append(items, it)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}

	if len(items) > 0 {
		placeholders := make([]string, len(items))
		tagArgs := make([]any, len(items))
		for i, it := range items {
			placeholders[i] = "?"
			tagArgs[i] = it.ID
		}
		tagRows, err := r.db.QueryContext(ctx,
			fmt.Sprintf(`SELECT mt.media_item_id, t.name FROM media_tags mt JOIN tags t ON t.id = mt.tag_id WHERE mt.media_item_id IN (%s) ORDER BY t.name COLLATE NOCASE ASC`, strings.Join(placeholders, ",")),
			tagArgs...,
		)
		if err != nil {
			return nil, err
		}
		defer tagRows.Close()
		for tagRows.Next() {
			var itemID, tagName string
			if err := tagRows.Scan(&itemID, &tagName); err != nil {
				return nil, err
			}
			if idx, ok := itemIdx[itemID]; ok {
				items[idx].Tags = append(items[idx].Tags, tagName)
			}
		}
	}

	return items, nil
}

// Locations

func (r *Repository) ListLocations(ctx context.Context) ([]Location, error) {
	rows, err := r.db.QueryContext(ctx, `
		SELECT l.id, l.name, l.description, l.created_at,
		       (SELECT COUNT(*) FROM media_items m WHERE m.location_id = l.id AND m.deleted_at IS NULL)
		FROM locations l
		ORDER BY l.name COLLATE NOCASE ASC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	locs := make([]Location, 0)
	for rows.Next() {
		var l Location
		if err := rows.Scan(&l.ID, &l.Name, &l.Description, &l.CreatedAt, &l.ItemCount); err != nil {
			return nil, err
		}
		locs = append(locs, l)
	}
	return locs, rows.Err()
}

func (r *Repository) CreateLocation(ctx context.Context, name, description string) (*Location, error) {
	name = strings.TrimSpace(name)
	if name == "" || len(name) > 80 {
		return nil, fmt.Errorf("%w: location name required", ErrInvalidInput)
	}
	l := &Location{
		ID:          uuid.NewString(),
		Name:        name,
		Description: strings.TrimSpace(description),
		CreatedAt:   time.Now().UTC().Format(time.RFC3339),
	}
	_, err := r.db.ExecContext(ctx, `INSERT INTO locations (id, name, description, created_at) VALUES (?, ?, ?, ?)`, l.ID, l.Name, l.Description, l.CreatedAt)
	if err != nil {
		return nil, err
	}
	return l, nil
}

func (r *Repository) DeleteLocation(ctx context.Context, id string) error {
	_, err := r.db.ExecContext(ctx, `DELETE FROM locations WHERE id = ?`, id)
	return err
}

func (r *Repository) UpdateLocation(ctx context.Context, id, name, description string) (*Location, error) {
	name = strings.TrimSpace(name)
	if name == "" || len(name) > 80 {
		return nil, fmt.Errorf("%w: location name required", ErrInvalidInput)
	}
	res, err := r.db.ExecContext(ctx, `UPDATE locations SET name = ?, description = ? WHERE id = ?`, name, strings.TrimSpace(description), id)
	if err != nil {
		return nil, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return nil, ErrNotFound
	}
	var l Location
	err = r.db.QueryRowContext(ctx, `SELECT id, name, description, created_at FROM locations WHERE id = ?`, id).
		Scan(&l.ID, &l.Name, &l.Description, &l.CreatedAt)
	if err != nil {
		return nil, err
	}
	return &l, nil
}

func (r *Repository) ListTags(ctx context.Context) ([]Tag, error) {
	rows, err := r.db.QueryContext(ctx, `
		SELECT t.id, t.name,
		       (SELECT COUNT(*) FROM media_tags mt JOIN media_items m ON m.id = mt.media_item_id WHERE mt.tag_id = t.id AND m.deleted_at IS NULL)
		FROM tags t
		ORDER BY t.name COLLATE NOCASE ASC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	tags := make([]Tag, 0)
	for rows.Next() {
		var t Tag
		if err := rows.Scan(&t.ID, &t.Name, &t.ItemCount); err != nil {
			return nil, err
		}
		tags = append(tags, t)
	}
	return tags, rows.Err()
}

func (r *Repository) CreateTag(ctx context.Context, name string) (*Tag, error) {
	name = strings.TrimSpace(name)
	if name == "" || len(name) > 48 {
		return nil, fmt.Errorf("%w: tag name required", ErrInvalidInput)
	}
	var existing Tag
	err := r.db.QueryRowContext(ctx, `SELECT id, name FROM tags WHERE name = ? COLLATE NOCASE`, name).Scan(&existing.ID, &existing.Name)
	if err == nil {
		return &existing, nil
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return nil, err
	}
	t := &Tag{ID: uuid.NewString(), Name: name}
	if _, err := r.db.ExecContext(ctx, `INSERT INTO tags (id, name) VALUES (?, ?)`, t.ID, t.Name); err != nil {
		return nil, err
	}
	return t, nil
}

func (r *Repository) UpdateTag(ctx context.Context, id, name string) (*Tag, error) {
	name = strings.TrimSpace(name)
	if name == "" || len(name) > 48 {
		return nil, fmt.Errorf("%w: tag name required", ErrInvalidInput)
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()

	res, err := tx.ExecContext(ctx, `UPDATE tags SET name = ? WHERE id = ?`, name, id)
	if err != nil {
		return nil, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return nil, ErrNotFound
	}

	itemIDs, err := queryStringListTx(ctx, tx, `SELECT media_item_id FROM media_tags WHERE tag_id = ?`, id)
	if err != nil {
		return nil, err
	}
	now := time.Now().UTC().Format(time.RFC3339)
	for _, itemID := range itemIDs {
		_, _ = tx.ExecContext(ctx, `UPDATE media_items SET updated_at = ? WHERE id = ?`, now, itemID)
		if err := refreshItemFTSTx(ctx, tx, itemID); err != nil {
			return nil, err
		}
	}

	if err := tx.Commit(); err != nil {
		return nil, err
	}
	return &Tag{ID: id, Name: name}, nil
}

func (r *Repository) DeleteTag(ctx context.Context, id string) error {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()

	itemIDs, err := queryStringListTx(ctx, tx, `SELECT media_item_id FROM media_tags WHERE tag_id = ?`, id)
	if err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM tags WHERE id = ?`, id); err != nil {
		return err
	}
	now := time.Now().UTC().Format(time.RFC3339)
	for _, itemID := range itemIDs {
		_, _ = tx.ExecContext(ctx, `UPDATE media_items SET updated_at = ? WHERE id = ?`, now, itemID)
		if err := refreshItemFTSTx(ctx, tx, itemID); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// Authors

func (r *Repository) BackfillAuthors(ctx context.Context) error {
	rows, err := r.db.QueryContext(ctx, `
		SELECT b.media_item_id, b.authors_json
		FROM book_details b
		JOIN media_items m ON m.id = b.media_item_id
		WHERE m.deleted_at IS NULL AND b.authors_json != '[]' AND b.authors_json != ''
	`)
	if err != nil {
		return err
	}
	type pair struct {
		id      string
		authors []string
	}
	var pairs []pair
	for rows.Next() {
		var id, raw string
		if err := rows.Scan(&id, &raw); err != nil {
			_ = rows.Close()
			return err
		}
		var list []string
		if err := json.Unmarshal([]byte(raw), &list); err == nil && len(list) > 0 {
			pairs = append(pairs, pair{id: id, authors: list})
		}
	}
	_ = rows.Close()

	if len(pairs) == 0 {
		return nil
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	for _, p := range pairs {
		if _, err := replaceAuthorsTx(ctx, tx, p.id, p.authors); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func (r *Repository) ListAuthors(ctx context.Context) ([]Author, error) {
	rows, err := r.db.QueryContext(ctx, `
		SELECT a.id, a.name, a.created_at,
		       (SELECT COUNT(*) FROM media_authors ma JOIN media_items m ON m.id = ma.media_item_id WHERE ma.author_id = a.id AND m.deleted_at IS NULL)
		FROM authors a
		ORDER BY a.name COLLATE NOCASE ASC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	authors := make([]Author, 0)
	for rows.Next() {
		var a Author
		if err := rows.Scan(&a.ID, &a.Name, &a.CreatedAt, &a.ItemCount); err != nil {
			return nil, err
		}
		authors = append(authors, a)
	}
	return authors, rows.Err()
}

func (r *Repository) CreateAuthor(ctx context.Context, name string) (*Author, error) {
	name = strings.TrimSpace(name)
	if name == "" || len(name) > 120 {
		return nil, fmt.Errorf("%w: author name required", ErrInvalidInput)
	}
	var existing Author
	err := r.db.QueryRowContext(ctx, `SELECT id, name, created_at FROM authors WHERE name = ? COLLATE NOCASE`, name).
		Scan(&existing.ID, &existing.Name, &existing.CreatedAt)
	if err == nil {
		return &existing, nil
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return nil, err
	}
	a := &Author{
		ID:        uuid.NewString(),
		Name:      name,
		CreatedAt: time.Now().UTC().Format(time.RFC3339),
	}
	if _, err := r.db.ExecContext(ctx, `INSERT INTO authors (id, name, created_at) VALUES (?, ?, ?)`, a.ID, a.Name, a.CreatedAt); err != nil {
		return nil, err
	}
	return a, nil
}

func (r *Repository) DeleteAuthor(ctx context.Context, id string) error {
	_, err := r.db.ExecContext(ctx, `DELETE FROM authors WHERE id = ?`, id)
	return err
}

func (r *Repository) UpdateAuthor(ctx context.Context, id, name string) (*Author, error) {
	name = strings.TrimSpace(name)
	if name == "" || len(name) > 120 {
		return nil, fmt.Errorf("%w: author name required", ErrInvalidInput)
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()

	res, err := tx.ExecContext(ctx, `UPDATE authors SET name = ? WHERE id = ?`, name, id)
	if err != nil {
		return nil, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return nil, ErrNotFound
	}

	itemIDs, err := queryStringListTx(ctx, tx, `SELECT media_item_id FROM media_authors WHERE author_id = ?`, id)
	if err != nil {
		return nil, err
	}
	now := time.Now().UTC().Format(time.RFC3339)
	for _, itemID := range itemIDs {
		names, err := queryStringListTx(ctx, tx, `
			SELECT a.name FROM media_authors ma
			JOIN authors a ON a.id = ma.author_id
			WHERE ma.media_item_id = ?
			ORDER BY ma.position ASC
		`, itemID)
		if err != nil {
			return nil, err
		}
		authorsJSON, _ := json.Marshal(names)
		if _, err := tx.ExecContext(ctx, `UPDATE book_details SET authors_json = ? WHERE media_item_id = ?`, string(authorsJSON), itemID); err != nil {
			return nil, err
		}
		_, _ = tx.ExecContext(ctx, `UPDATE media_items SET updated_at = ? WHERE id = ?`, now, itemID)
		if err := refreshItemFTSTx(ctx, tx, itemID); err != nil {
			return nil, err
		}
	}

	var a Author
	if err := tx.QueryRowContext(ctx, `SELECT id, name, created_at FROM authors WHERE id = ?`, id).Scan(&a.ID, &a.Name, &a.CreatedAt); err != nil {
		return nil, err
	}
	if err := tx.Commit(); err != nil {
		return nil, err
	}
	return &a, nil
}

func (r *Repository) BulkUpdateItems(ctx context.Context, userID string, in BulkUpdateInput) (int, error) {
	if len(in.ItemIDs) == 0 {
		return 0, fmt.Errorf("%w: item_ids required", ErrInvalidInput)
	}
	if in.SetStatus && !isValidStatus(in.Status) {
		return 0, fmt.Errorf("%w: invalid status", ErrInvalidInput)
	}
	if in.SetProgressStatus {
		switch in.ProgressStatus {
		case "unread", "reading", "finished", "abandoned":
		default:
			return 0, fmt.Errorf("%w: invalid progress_status", ErrInvalidInput)
		}
	}
	if in.SetRating && (in.Rating < 0 || in.Rating > 5) {
		return 0, fmt.Errorf("%w: rating must be 0..5", ErrInvalidInput)
	}

	now := time.Now().UTC().Format(time.RFC3339)
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer func() { _ = tx.Rollback() }()

	updated := 0
	for _, id := range in.ItemIDs {
		var exists int
		if err := tx.QueryRowContext(ctx, `SELECT 1 FROM media_items WHERE id = ? AND deleted_at IS NULL`, id).Scan(&exists); err != nil {
			continue
		}

		if in.SetLocation {
			if _, err := tx.ExecContext(ctx, `UPDATE media_items SET location_id = ?, updated_at = ? WHERE id = ?`, nullStrPtr(in.LocationID), now, id); err != nil {
				return 0, err
			}
		}
		if in.SetOwner {
			if _, err := tx.ExecContext(ctx, `UPDATE media_items SET owner_id = ?, updated_at = ? WHERE id = ?`, nullStrPtr(in.OwnerID), now, id); err != nil {
				return 0, err
			}
		}
		if in.SetStatus {
			if _, err := tx.ExecContext(ctx, `UPDATE media_items SET status = ?, updated_at = ? WHERE id = ?`, in.Status, now, id); err != nil {
				return 0, err
			}
		}
		if in.SetAuthors {
			cleanAuthors, err := replaceAuthorsTx(ctx, tx, id, in.Authors)
			if err != nil {
				return 0, err
			}
			authorsJSON, _ := json.Marshal(cleanAuthors)
			if _, err := tx.ExecContext(ctx, `UPDATE book_details SET authors_json = ? WHERE media_item_id = ?`, string(authorsJSON), id); err != nil {
				return 0, err
			}
		}
		if len(in.AddTags) > 0 {
			existingTags, err := queryStringListTx(ctx, tx, `SELECT t.name FROM media_tags mt JOIN tags t ON t.id = mt.tag_id WHERE mt.media_item_id = ?`, id)
			if err != nil {
				return 0, err
			}
			combined := append(existingTags, in.AddTags...)
			if _, err := replaceTagsTx(ctx, tx, id, combined); err != nil {
				return 0, err
			}
		}
		if in.SetProgressStatus || in.SetRating {
			var curProg, curNotes string
			var curRating int
			err := tx.QueryRowContext(ctx, `SELECT progress_status, rating, personal_notes FROM user_item_states WHERE user_id = ? AND media_item_id = ?`, userID, id).
				Scan(&curProg, &curRating, &curNotes)
			if errors.Is(err, sql.ErrNoRows) {
				curProg = "unread"
			} else if err != nil {
				return 0, err
			}
			if in.SetProgressStatus {
				curProg = in.ProgressStatus
			}
			if in.SetRating {
				curRating = in.Rating
			}
			if _, err := tx.ExecContext(ctx, `
				INSERT INTO user_item_states (user_id, media_item_id, progress_status, rating, personal_notes, updated_at)
				VALUES (?, ?, ?, ?, ?, ?)
				ON CONFLICT(user_id, media_item_id) DO UPDATE SET
					progress_status = excluded.progress_status,
					rating = excluded.rating,
					updated_at = excluded.updated_at
			`, userID, id, curProg, curRating, curNotes, now); err != nil {
				return 0, err
			}
		}

		_, _ = tx.ExecContext(ctx, `UPDATE media_items SET updated_at = ? WHERE id = ?`, now, id)
		if in.SetAuthors || len(in.AddTags) > 0 {
			if err := refreshItemFTSTx(ctx, tx, id); err != nil {
				return 0, err
			}
		}
		updated++
	}

	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return updated, nil
}

func queryStringListTx(ctx context.Context, tx *sql.Tx, query string, args ...any) ([]string, error) {
	rows, err := tx.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]string, 0)
	for rows.Next() {
		var s string
		if err := rows.Scan(&s); err != nil {
			return nil, err
		}
		out = append(out, s)
	}
	return out, rows.Err()
}

func refreshItemFTSTx(ctx context.Context, tx *sql.Tx, itemID string) error {
	var title, subtitle, barcode, notes string
	var authorsJSON, series, publisher sql.NullString
	err := tx.QueryRowContext(ctx, `
		SELECT m.title, m.subtitle, m.barcode, m.notes, b.authors_json, b.series_name, b.publisher
		FROM media_items m
		LEFT JOIN book_details b ON b.media_item_id = m.id
		WHERE m.id = ? AND m.deleted_at IS NULL
	`, itemID).Scan(&title, &subtitle, &barcode, &notes, &authorsJSON, &series, &publisher)
	if err != nil {
		return err
	}
	var authors []string
	if authorsJSON.Valid && authorsJSON.String != "" {
		_ = json.Unmarshal([]byte(authorsJSON.String), &authors)
	}
	tags, err := queryStringListTx(ctx, tx, `SELECT t.name FROM media_tags mt JOIN tags t ON t.id = mt.tag_id WHERE mt.media_item_id = ?`, itemID)
	if err != nil {
		return err
	}
	return upsertFTSTx(ctx, tx, itemID, title, subtitle, &BookDetails{
		Authors:    authors,
		SeriesName: series.String,
		Publisher:  publisher.String,
	}, barcode, notes, tags)
}

func replaceAuthorsTx(ctx context.Context, tx *sql.Tx, itemID string, authors []string) ([]string, error) {
	if _, err := tx.ExecContext(ctx, `DELETE FROM media_authors WHERE media_item_id = ?`, itemID); err != nil {
		return nil, err
	}
	seen := make(map[string]struct{})
	clean := make([]string, 0, len(authors))
	now := time.Now().UTC().Format(time.RFC3339)

	for _, raw := range authors {
		name := strings.TrimSpace(raw)
		if name == "" || len(name) > 120 {
			continue
		}
		lower := strings.ToLower(name)
		if _, dup := seen[lower]; dup {
			continue
		}
		seen[lower] = struct{}{}

		var authorID, canonicalName string
		err := tx.QueryRowContext(ctx, `SELECT id, name FROM authors WHERE name = ? COLLATE NOCASE`, name).Scan(&authorID, &canonicalName)
		if errors.Is(err, sql.ErrNoRows) {
			authorID = uuid.NewString()
			canonicalName = name
			if _, err := tx.ExecContext(ctx, `INSERT INTO authors (id, name, created_at) VALUES (?, ?, ?)`, authorID, canonicalName, now); err != nil {
				return nil, err
			}
		} else if err != nil {
			return nil, err
		}

		clean = append(clean, canonicalName)
		if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO media_authors (media_item_id, author_id, position) VALUES (?, ?, ?)`, itemID, authorID, len(clean)-1); err != nil {
			return nil, err
		}
	}
	return clean, nil
}

// Helpers

func replaceTagsTx(ctx context.Context, tx *sql.Tx, itemID string, tags []string) ([]string, error) {
	if _, err := tx.ExecContext(ctx, `DELETE FROM media_tags WHERE media_item_id = ?`, itemID); err != nil {
		return nil, err
	}
	seen := make(map[string]struct{})
	clean := make([]string, 0, len(tags))
	for _, raw := range tags {
		name := strings.TrimSpace(raw)
		if name == "" || len(name) > 48 {
			continue
		}
		lower := strings.ToLower(name)
		if _, dup := seen[lower]; dup {
			continue
		}
		seen[lower] = struct{}{}
		clean = append(clean, name)

		var tagID string
		err := tx.QueryRowContext(ctx, `SELECT id FROM tags WHERE name = ? COLLATE NOCASE`, name).Scan(&tagID)
		if errors.Is(err, sql.ErrNoRows) {
			tagID = uuid.NewString()
			if _, err := tx.ExecContext(ctx, `INSERT INTO tags (id, name) VALUES (?, ?)`, tagID, name); err != nil {
				return nil, err
			}
		} else if err != nil {
			return nil, err
		}
		if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO media_tags (media_item_id, tag_id) VALUES (?, ?)`, itemID, tagID); err != nil {
			return nil, err
		}
	}
	return clean, nil
}

func upsertFTSTx(ctx context.Context, tx *sql.Tx, id, title, subtitle string, book *BookDetails, barcode, notes string, tags []string) error {
	if _, err := tx.ExecContext(ctx, `DELETE FROM media_fts WHERE media_item_id = ?`, id); err != nil {
		return err
	}
	var authors, series, publisher string
	if book != nil {
		authors = strings.Join(book.Authors, " ")
		series = book.SeriesName
		publisher = book.Publisher
	}
	_, err := tx.ExecContext(ctx, `
		INSERT INTO media_fts (media_item_id, title, subtitle, authors, series_name, publisher, barcode, notes, tags)
		VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
	`, id, title, subtitle, authors, series, publisher, barcode, notes, strings.Join(tags, " "))
	return err
}

func buildFTSQuery(raw string) string {
	fields := strings.Fields(raw)
	terms := make([]string, 0, len(fields))
	for _, f := range fields {
		cleaned := strings.Map(func(r rune) rune {
			if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r > 127 {
				return r
			}
			return -1
		}, f)
		if cleaned != "" {
			terms = append(terms, `"`+cleaned+`"*`)
		}
	}
	return strings.Join(terms, " ")
}

func normalizeBarcode(s string) string {
	var b strings.Builder
	for _, r := range strings.ToUpper(strings.TrimSpace(s)) {
		if (r >= '0' && r <= '9') || r == 'X' {
			b.WriteRune(r)
		}
	}
	return b.String()
}

func isValidStatus(s string) bool {
	switch s {
	case "owned", "wishlist", "lent", "sold":
		return true
	default:
		return false
	}
}

func nullStrPtr(p *string) any {
	if p == nil || strings.TrimSpace(*p) == "" {
		return nil
	}
	return strings.TrimSpace(*p)
}
