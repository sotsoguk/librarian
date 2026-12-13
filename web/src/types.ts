export interface User {
  id: string;
  username: string;
  display_name: string;
  is_admin: boolean;
  created_at: string;
}

export interface BookDetails {
  authors: string[];
  isbn10: string;
  isbn13: string;
  publisher: string;
  published_year: number;
  page_count: number;
  language: string;
  series_name: string;
  series_index: string;
  description: string;
  genre: string;
}

export interface UserItemState {
  progress_status: 'unread' | 'reading' | 'finished' | 'abandoned';
  rating: number;
  personal_notes: string;
  updated_at?: string;
}

export interface MediaItem {
  id: string;
  media_type: 'book' | 'vinyl';
  title: string;
  subtitle: string;
  barcode: string;
  cover_url?: string;
  location_id: string | null;
  location_name?: string;
  owner_id: string | null;
  owner_name?: string;
  status: 'owned' | 'wishlist' | 'lent' | 'sold';
  lent_to: string;
  lent_at: string;
  notes: string;
  tags: string[];
  book?: BookDetails;
  my_state?: UserItemState;
  created_at: string;
  updated_at: string;
}

export interface Location {
  id: string;
  name: string;
  description: string;
  item_count?: number;
  created_at: string;
}

export interface Tag {
  id: string;
  name: string;
  item_count?: number;
}

export interface Author {
  id: string;
  name: string;
  item_count?: number;
  created_at?: string;
}

export interface BookLookupResult {
  isbn10: string;
  isbn13: string;
  title: string;
  subtitle: string;
  authors: string[];
  publisher: string;
  published_year: number;
  page_count: number;
  language: string;
  series_name: string;
  series_index: string;
  description: string;
  genre: string;
  cover_url: string;
  sources: string[];
}

export interface CreateItemPayload {
  media_type: 'book';
  title: string;
  subtitle: string;
  barcode: string;
  cover_url: string;
  location_id: string | null;
  owner_id: string | null;
  status: 'owned' | 'wishlist' | 'lent' | 'sold';
  lent_to: string;
  lent_at: string;
  notes: string;
  tags: string[];
  book: BookDetails;
}

export interface BulkUpdatePayload {
  item_ids: string[];
  set_location?: boolean;
  location_id?: string | null;
  set_owner?: boolean;
  owner_id?: string | null;
  set_status?: boolean;
  status?: 'owned' | 'wishlist' | 'lent' | 'sold';
  set_authors?: boolean;
  authors?: string[];
  set_progress_status?: boolean;
  progress_status?: 'unread' | 'reading' | 'finished' | 'abandoned';
  set_rating?: boolean;
  rating?: number;
  add_tags?: string[];
}
