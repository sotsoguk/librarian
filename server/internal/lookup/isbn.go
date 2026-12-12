package lookup

import (
	"context"
	"encoding/json"
	"encoding/xml"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var ErrInvalidISBN = errors.New("invalid ISBN")

type BookLookupResult struct {
	ISBN10        string   `json:"isbn10"`
	ISBN13        string   `json:"isbn13"`
	Title         string   `json:"title"`
	Subtitle      string   `json:"subtitle"`
	Authors       []string `json:"authors"`
	Publisher     string   `json:"publisher"`
	PublishedYear int      `json:"published_year"`
	PageCount     int      `json:"page_count"`
	Language      string   `json:"language"`
	SeriesName    string   `json:"series_name"`
	SeriesIndex   string   `json:"series_index"`
	Description   string   `json:"description"`
	Genre         string   `json:"genre"`
	CoverURL      string   `json:"cover_url"`
	Sources       []string `json:"sources"`
}

type Service struct {
	client *http.Client
}

func NewService() *Service {
	return &Service{
		client: &http.Client{
			Timeout: 8 * time.Second,
		},
	}
}

// NormalizeISBN cleans an ISBN and returns (isbn10, isbn13, err).
func NormalizeISBN(raw string) (string, string, error) {
	var b strings.Builder
	for _, r := range strings.ToUpper(strings.TrimSpace(raw)) {
		if (r >= '0' && r <= '9') || r == 'X' {
			b.WriteRune(r)
		}
	}
	clean := b.String()
	switch len(clean) {
	case 10:
		isbn13, err := isbn10To13(clean)
		if err != nil {
			return "", "", err
		}
		return clean, isbn13, nil
	case 13:
		if !isDigits(clean) {
			return "", "", ErrInvalidISBN
		}
		isbn10 := ""
		if strings.HasPrefix(clean, "978") {
			isbn10 = isbn13To10(clean)
		}
		return isbn10, clean, nil
	default:
		return "", "", ErrInvalidISBN
	}
}

func isbn10To13(isbn10 string) (string, error) {
	if len(isbn10) != 10 || !isDigits(isbn10[:9]) {
		return "", ErrInvalidISBN
	}
	core := "978" + isbn10[:9]
	sum := 0
	for i := 0; i < 12; i++ {
		d := int(core[i] - '0')
		if i%2 == 0 {
			sum += d
		} else {
			sum += 3 * d
		}
	}
	check := (10 - (sum % 10)) % 10
	return core + strconv.Itoa(check), nil
}

func isbn13To10(isbn13 string) string {
	core := isbn13[3:12]
	sum := 0
	for i := 0; i < 9; i++ {
		sum += int(core[i]-'0') * (10 - i)
	}
	rem := (11 - (sum % 11)) % 11
	if rem == 10 {
		return core + "X"
	}
	return core + strconv.Itoa(rem)
}

func isDigits(s string) bool {
	for _, r := range s {
		if r < '0' || r > '9' {
			return false
		}
	}
	return true
}

// LookupISBN queries DNB (best for German books), Google Books (great for English, descriptions & covers),
// and Open Library as fallback, then merges the results.
func (s *Service) LookupISBN(ctx context.Context, rawISBN string) (*BookLookupResult, error) {
	isbn10, isbn13, err := NormalizeISBN(rawISBN)
	if err != nil {
		return nil, err
	}

	merged := &BookLookupResult{
		ISBN10:  isbn10,
		ISBN13:  isbn13,
		Authors: []string{},
		Sources: []string{},
	}

	// 1. DNB SRU API (German National Library)
	if dnbRes, err := s.fetchDNB(ctx, isbn13); err == nil && dnbRes != nil && dnbRes.Title != "" {
		mergeResult(merged, dnbRes, "dnb")
	}

	// 2. Google Books API (always query if missing description, cover, or title)
	if merged.Title == "" || merged.CoverURL == "" || merged.Description == "" {
		if gbRes, err := s.fetchGoogleBooks(ctx, isbn13); err == nil && gbRes != nil && gbRes.Title != "" {
			mergeResult(merged, gbRes, "google_books")
		}
	}

	// 3. Open Library fallback
	if merged.Title == "" || merged.CoverURL == "" {
		if olRes, err := s.fetchOpenLibrary(ctx, isbn13); err == nil && olRes != nil && (olRes.Title != "" || olRes.CoverURL != "") {
			mergeResult(merged, olRes, "open_library")
		}
	}

	// 4. Direct cover fallback (DNB MVB cover -> Open Library direct cover)
	if merged.CoverURL == "" {
		if cover := s.probeCoverURL(ctx, isbn13); cover != "" {
			merged.CoverURL = cover
		}
	}

	return merged, nil
}

func (s *Service) probeCoverURL(ctx context.Context, isbn13 string) string {
	candidates := []string{
		"https://portal.dnb.de/opac/mvb/cover?isbn=" + isbn13,
		"https://covers.openlibrary.org/b/isbn/" + isbn13 + "-L.jpg?default=false",
	}
	for _, cand := range candidates {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, cand, nil)
		if err != nil {
			continue
		}
		req.Header.Set("User-Agent", "agLibrarian/1.0")
		resp, err := s.client.Do(req)
		if err != nil {
			continue
		}
		ct := strings.ToLower(resp.Header.Get("Content-Type"))
		buf, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
		_ = resp.Body.Close()
		if resp.StatusCode == http.StatusOK && strings.HasPrefix(ct, "image/") && len(buf) >= 512 {
			return cand
		}
	}
	return ""
}

func mergeResult(dst, src *BookLookupResult, source string) {
	dst.Sources = append(dst.Sources, source)
	if dst.Title == "" {
		dst.Title = src.Title
	}
	if dst.Subtitle == "" {
		dst.Subtitle = src.Subtitle
	}
	if len(dst.Authors) == 0 && len(src.Authors) > 0 {
		dst.Authors = src.Authors
	}
	if dst.Publisher == "" {
		dst.Publisher = src.Publisher
	}
	if dst.PublishedYear == 0 {
		dst.PublishedYear = src.PublishedYear
	}
	if dst.PageCount == 0 {
		dst.PageCount = src.PageCount
	}
	if dst.Language == "" {
		dst.Language = src.Language
	}
	if dst.SeriesName == "" {
		dst.SeriesName = src.SeriesName
	}
	if dst.SeriesIndex == "" {
		dst.SeriesIndex = src.SeriesIndex
	}
	if dst.Description == "" {
		dst.Description = src.Description
	}
	if dst.Genre == "" {
		dst.Genre = src.Genre
	}
	if dst.CoverURL == "" {
		dst.CoverURL = src.CoverURL
	}
}

// --- DNB SRU (MARC21-XML) ---

type dnbSRUResponse struct {
	Records []struct {
		RecordData struct {
			Record dnbMarcRecord `xml:"record"`
		} `xml:"recordData"`
	} `xml:"records>record"`
}

type dnbMarcRecord struct {
	DataFields []struct {
		Tag       string `xml:"tag,attr"`
		SubFields []struct {
			Code  string `xml:"code,attr"`
			Value string `xml:",chardata"`
		} `xml:"subfield"`
	} `xml:"datafield"`
}

var yearRegex = regexp.MustCompile(`\b(19|20)\d{2}\b`)
var pageRegex = regexp.MustCompile(`\b(\d{1,5})\s*(?:Seiten|S\.|pages|p\.)`)

func (s *Service) fetchDNB(ctx context.Context, isbn13 string) (*BookLookupResult, error) {
	u := fmt.Sprintf("https://services.dnb.de/sru/dnb?version=1.1&operation=searchRetrieve&query=%s&recordSchema=MARC21-xml&maximumRecords=1",
		url.QueryEscape("isbn="+isbn13))

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "agLibrarian/1.0")

	resp, err := s.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("dnb status %d", resp.StatusCode)
	}

	return parseDNBMARC(io.LimitReader(resp.Body, 2*1024*1024))
}

func parseDNBMARC(r io.Reader) (*BookLookupResult, error) {
	dec := xml.NewDecoder(r)
	// Disable custom external entity expansion for XML safety.
	dec.Entity = map[string]string{}
	dec.Strict = false

	var parsed dnbSRUResponse
	if err := dec.Decode(&parsed); err != nil {
		return nil, err
	}
	if len(parsed.Records) == 0 {
		return nil, nil
	}

	rec := parsed.Records[0].RecordData.Record
	res := &BookLookupResult{Authors: []string{}}
	seenAuthors := map[string]struct{}{}

	for _, df := range rec.DataFields {
		sub := map[string]string{}
		for _, sf := range df.SubFields {
			if _, exists := sub[sf.Code]; !exists {
				sub[sf.Code] = strings.TrimSpace(sf.Value)
			}
		}

		switch df.Tag {
		case "245":
			res.Title = cleanMARCText(sub["a"])
			res.Subtitle = cleanMARCText(sub["b"])
		case "100", "700":
			if name := cleanAuthorName(sub["a"]); name != "" {
				if _, ok := seenAuthors[name]; !ok {
					seenAuthors[name] = struct{}{}
					res.Authors = append(res.Authors, name)
				}
			}
		case "264", "260":
			if res.Publisher == "" {
				res.Publisher = cleanMARCText(sub["b"])
			}
			if res.PublishedYear == 0 {
				if m := yearRegex.FindString(sub["c"]); m != "" {
					res.PublishedYear, _ = strconv.Atoi(m)
				}
			}
		case "300":
			if res.PageCount == 0 {
				if m := pageRegex.FindStringSubmatch(sub["a"]); len(m) > 1 {
					res.PageCount, _ = strconv.Atoi(m[1])
				}
			}
		case "041":
			if res.Language == "" {
				res.Language = normalizeLang(sub["a"])
			}
		case "490", "830":
			if res.SeriesName == "" {
				res.SeriesName = cleanMARCText(sub["a"])
				res.SeriesIndex = cleanMARCText(sub["v"])
			}
		}
	}

	return res, nil
}

func cleanMARCText(s string) string {
	s = strings.TrimSpace(s)
	s = strings.TrimRight(s, " /:;,.")
	// DNB sometimes uses non-sorting markers like Der
	s = strings.ReplaceAll(s, "\u0098", "")
	s = strings.ReplaceAll(s, "\u009c", "")
	return strings.TrimSpace(s)
}

func cleanAuthorName(s string) string {
	s = cleanMARCText(s)
	if s == "" {
		return ""
	}
	// Convert "Nachname, Vorname" -> "Vorname Nachname"
	if parts := strings.SplitN(s, ",", 2); len(parts) == 2 {
		first := strings.TrimSpace(parts[1])
		last := strings.TrimSpace(parts[0])
		if first != "" && last != "" {
			return first + " " + last
		}
	}
	return s
}

func normalizeLang(code string) string {
	switch strings.ToLower(strings.TrimSpace(code)) {
	case "ger", "deu", "de":
		return "de"
	case "eng", "en":
		return "en"
	case "fre", "fra", "fr":
		return "fr"
	default:
		return strings.ToLower(strings.TrimSpace(code))
	}
}

// --- Google Books API ---

type googleBooksResponse struct {
	Items []struct {
		VolumeInfo struct {
			Title         string   `json:"title"`
			Subtitle      string   `json:"subtitle"`
			Authors       []string `json:"authors"`
			Publisher     string   `json:"publisher"`
			PublishedDate string   `json:"publishedDate"`
			PageCount     int      `json:"pageCount"`
			Language      string   `json:"language"`
			Description   string   `json:"description"`
			Categories    []string `json:"categories"`
			ImageLinks    struct {
				Thumbnail      string `json:"thumbnail"`
				SmallThumbnail string `json:"smallThumbnail"`
			} `json:"imageLinks"`
		} `json:"volumeInfo"`
	} `json:"items"`
}

func (s *Service) fetchGoogleBooks(ctx context.Context, isbn13 string) (*BookLookupResult, error) {
	u := "https://www.googleapis.com/books/v1/volumes?q=isbn:" + url.QueryEscape(isbn13)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "agLibrarian/1.0")

	resp, err := s.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("google books status %d", resp.StatusCode)
	}

	var parsed googleBooksResponse
	if err := json.NewDecoder(io.LimitReader(resp.Body, 2*1024*1024)).Decode(&parsed); err != nil {
		return nil, err
	}
	if len(parsed.Items) == 0 {
		return nil, nil
	}

	v := parsed.Items[0].VolumeInfo
	res := &BookLookupResult{
		Title:       strings.TrimSpace(v.Title),
		Subtitle:    strings.TrimSpace(v.Subtitle),
		Authors:     v.Authors,
		Publisher:   strings.TrimSpace(v.Publisher),
		PageCount:   v.PageCount,
		Language:    normalizeLang(v.Language),
		Description: strings.TrimSpace(v.Description),
	}
	if m := yearRegex.FindString(v.PublishedDate); m != "" {
		res.PublishedYear, _ = strconv.Atoi(m)
	}
	if len(v.Categories) > 0 {
		res.Genre = strings.TrimSpace(v.Categories[0])
	}
	cover := v.ImageLinks.Thumbnail
	if cover == "" {
		cover = v.ImageLinks.SmallThumbnail
	}
	if cover != "" {
		cover = strings.Replace(cover, "http://", "https://", 1)
		res.CoverURL = cover
	}
	return res, nil
}

// --- Open Library API ---

type openLibraryBook struct {
	Title         string `json:"title"`
	Subtitle      string `json:"subtitle"`
	NumberOfPages int    `json:"number_of_pages"`
	PublishDate   string `json:"publish_date"`
	Authors       []struct {
		Name string `json:"name"`
	} `json:"authors"`
	Publishers []struct {
		Name string `json:"name"`
	} `json:"publishers"`
	Cover struct {
		Large  string `json:"large"`
		Medium string `json:"medium"`
	} `json:"cover"`
}

func (s *Service) fetchOpenLibrary(ctx context.Context, isbn13 string) (*BookLookupResult, error) {
	key := "ISBN:" + isbn13
	u := fmt.Sprintf("https://openlibrary.org/api/books?bibkeys=%s&format=json&jscmd=data", url.QueryEscape(key))
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "agLibrarian/1.0")

	resp, err := s.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("open library status %d", resp.StatusCode)
	}

	var raw map[string]openLibraryBook
	if err := json.NewDecoder(io.LimitReader(resp.Body, 2*1024*1024)).Decode(&raw); err != nil {
		return nil, err
	}
	b, ok := raw[key]
	if !ok {
		return nil, nil
	}

	authors := make([]string, 0, len(b.Authors))
	for _, a := range b.Authors {
		if name := strings.TrimSpace(a.Name); name != "" {
			authors = append(authors, name)
		}
	}
	publisher := ""
	if len(b.Publishers) > 0 {
		publisher = strings.TrimSpace(b.Publishers[0].Name)
	}
	year := 0
	if m := yearRegex.FindString(b.PublishDate); m != "" {
		year, _ = strconv.Atoi(m)
	}
	cover := b.Cover.Large
	if cover == "" {
		cover = b.Cover.Medium
	}

	return &BookLookupResult{
		Title:         strings.TrimSpace(b.Title),
		Subtitle:      strings.TrimSpace(b.Subtitle),
		Authors:       authors,
		Publisher:     publisher,
		PublishedYear: year,
		PageCount:     b.NumberOfPages,
		CoverURL:      cover,
	}, nil
}
