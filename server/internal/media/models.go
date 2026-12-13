package media

type MediaItem struct {
	ID            string          `json:"id"`
	MediaType     string          `json:"media_type"`
	Title         string          `json:"title"`
	Subtitle      string          `json:"subtitle"`
	Barcode       string          `json:"barcode"`
	CoverURL      string          `json:"cover_url,omitempty"`
	CoverFilename string          `json:"-"`
	LocationID    *string         `json:"location_id"`
	LocationName  string          `json:"location_name,omitempty"`
	OwnerID       *string         `json:"owner_id"`
	OwnerName     string          `json:"owner_name,omitempty"`
	Status        string          `json:"status"`
	LentTo        string          `json:"lent_to"`
	LentAt        string          `json:"lent_at"`
	Notes         string          `json:"notes"`
	Tags          []string        `json:"tags"`
	Book          *BookDetails    `json:"book,omitempty"`
	MyState       *UserItemState  `json:"my_state,omitempty"`
	CreatedBy     *string         `json:"created_by,omitempty"`
	CreatedAt     string          `json:"created_at"`
	UpdatedAt     string          `json:"updated_at"`
	DeletedAt     *string         `json:"deleted_at,omitempty"`
}

type BookDetails struct {
	Authors       []string `json:"authors"`
	ISBN10        string   `json:"isbn10"`
	ISBN13        string   `json:"isbn13"`
	Publisher     string   `json:"publisher"`
	PublishedYear int      `json:"published_year"`
	PageCount     int      `json:"page_count"`
	Language      string   `json:"language"`
	SeriesName    string   `json:"series_name"`
	SeriesIndex   string   `json:"series_index"`
	Description   string   `json:"description"`
	Genre         string   `json:"genre"`
}

type UserItemState struct {
	ProgressStatus string `json:"progress_status"`
	Rating         int    `json:"rating"`
	PersonalNotes  string `json:"personal_notes"`
	UpdatedAt      string `json:"updated_at,omitempty"`
}

type Location struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Description string `json:"description"`
	ItemCount   int    `json:"item_count,omitempty"`
	CreatedAt   string `json:"created_at"`
}

type Tag struct {
	ID        string `json:"id"`
	Name      string `json:"name"`
	ItemCount int    `json:"item_count,omitempty"`
}

type Author struct {
	ID        string `json:"id"`
	Name      string `json:"name"`
	ItemCount int    `json:"item_count,omitempty"`
	CreatedAt string `json:"created_at,omitempty"`
}

type CreateItemInput struct {
	MediaType     string       `json:"media_type"`
	Title         string       `json:"title"`
	Subtitle      string       `json:"subtitle"`
	Barcode       string       `json:"barcode"`
	CoverURL      string       `json:"cover_url"`
	LocationID    *string      `json:"location_id"`
	OwnerID       *string      `json:"owner_id"`
	Status        string       `json:"status"`
	LentTo        string       `json:"lent_to"`
	LentAt        string       `json:"lent_at"`
	Notes         string       `json:"notes"`
	Tags          []string     `json:"tags"`
	Book          *BookDetails `json:"book"`
}

type ListFilter struct {
	Query          string
	MediaType      string
	OwnerID        string // "shared" for NULL, or user UUID
	LocationID     string
	Status         string
	Tag            string
	Author         string
	ProgressStatus string
	Barcode        string
	SortBy         string // updated_desc, title_asc, author_asc, year_desc
	Limit          int
	Offset         int
}

type SyncResponse struct {
	ServerTime string       `json:"server_time"`
	Items      []MediaItem  `json:"items"`
	DeletedIDs []string     `json:"deleted_ids"`
	Locations  []Location   `json:"locations"`
	Tags       []Tag        `json:"tags"`
	Authors    []Author     `json:"authors"`
}

type BulkUpdateInput struct {
	ItemIDs           []string `json:"item_ids"`
	SetLocation       bool     `json:"set_location"`
	LocationID        *string  `json:"location_id"`
	SetOwner          bool     `json:"set_owner"`
	OwnerID           *string  `json:"owner_id"`
	SetStatus         bool     `json:"set_status"`
	Status            string   `json:"status"`
	SetAuthors        bool     `json:"set_authors"`
	Authors           []string `json:"authors"`
	SetProgressStatus bool     `json:"set_progress_status"`
	ProgressStatus    string   `json:"progress_status"`
	SetRating         bool     `json:"set_rating"`
	Rating            int      `json:"rating"`
	AddTags           []string `json:"add_tags"`
}
