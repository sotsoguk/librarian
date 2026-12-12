package lookup

import (
	"strings"
	"testing"
)

func TestNormalizeISBN(t *testing.T) {
	isbn10, isbn13, err := NormalizeISBN("978-3-453-32145-8")
	if err != nil {
		t.Fatalf("unexpected err: %v", err)
	}
	if isbn13 != "9783453321458" {
		t.Fatalf("got isbn13 %q", isbn13)
	}
	if isbn10 != "3453321456" {
		t.Fatalf("got isbn10 %q", isbn10)
	}

	i10, i13, err := NormalizeISBN("3-453-32145-6")
	if err != nil {
		t.Fatalf("unexpected err: %v", err)
	}
	if i10 != "3453321456" || i13 != "9783453321458" {
		t.Fatalf("conversion mismatch: %q / %q", i10, i13)
	}

	if _, _, err := NormalizeISBN("12345"); err == nil {
		t.Fatalf("expected error for invalid isbn")
	}
}

func TestParseDNBMARC(t *testing.T) {
	sample := `<?xml version="1.0" encoding="UTF-8"?>
<searchRetrieveResponse>
  <records>
    <record>
      <recordData>
        <record>
          <datafield tag="100"><subfield code="a">Ende, Michael</subfield></datafield>
          <datafield tag="245"><subfield code="a">Die unendliche Geschichte :</subfield><subfield code="b">von A bis Z</subfield></datafield>
          <datafield tag="264"><subfield code="b">Thienemann</subfield><subfield code="c">2019</subfield></datafield>
          <datafield tag="300"><subfield code="a">480 Seiten</subfield></datafield>
          <datafield tag="041"><subfield code="a">ger</subfield></datafield>
        </record>
      </recordData>
    </record>
  </records>
</searchRetrieveResponse>`

	res, err := parseDNBMARC(strings.NewReader(sample))
	if err != nil {
		t.Fatalf("parse failed: %v", err)
	}
	if res.Title != "Die unendliche Geschichte" {
		t.Fatalf("unexpected title: %q", res.Title)
	}
	if len(res.Authors) != 1 || res.Authors[0] != "Michael Ende" {
		t.Fatalf("unexpected authors: %#v", res.Authors)
	}
	if res.Publisher != "Thienemann" || res.PublishedYear != 2019 || res.PageCount != 480 || res.Language != "de" {
		t.Fatalf("unexpected fields: %+v", res)
	}
}
