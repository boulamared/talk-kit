CREATE TABLE IF NOT EXISTS app_state (id INTEGER PRIMARY KEY CHECK (id = 1), poll TEXT, is_open INTEGER NOT NULL);
INSERT OR IGNORE INTO app_state (id, poll, is_open) VALUES (1, NULL, 1);
CREATE TABLE IF NOT EXISTS door (id INTEGER PRIMARY KEY CHECK (id = 1), code TEXT NOT NULL, is_open INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS poll_round (poll_id TEXT PRIMARY KEY, round INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS vote (poll_id TEXT NOT NULL, round INTEGER NOT NULL, session_id TEXT NOT NULL, option_index INTEGER NOT NULL,
  PRIMARY KEY (poll_id, round, session_id));
CREATE TABLE IF NOT EXISTS opinion (id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL, text TEXT NOT NULL, at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS question_pick (question_id INTEGER PRIMARY KEY, at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS question (id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL, text TEXT NOT NULL, at INTEGER NOT NULL, answered INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS payment (session_id TEXT NOT NULL, invoice_id TEXT NOT NULL, amount INTEGER NOT NULL, at INTEGER NOT NULL,
  PRIMARY KEY (session_id, invoice_id));
CREATE TABLE IF NOT EXISTS event (id INTEGER PRIMARY KEY AUTOINCREMENT, svc TEXT NOT NULL, tool TEXT NOT NULL, ok INTEGER NOT NULL, at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS application (id TEXT PRIMARY KEY, session_id TEXT NOT NULL, path TEXT NOT NULL, message TEXT NOT NULL,
  file_name TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL, content BLOB NOT NULL, at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS talk_signup (talk_id TEXT NOT NULL, session_id TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (talk_id, session_id));
CREATE TABLE IF NOT EXISTS reservation (id TEXT PRIMARY KEY, session_id TEXT NOT NULL, name TEXT NOT NULL, email TEXT NOT NULL,
  company TEXT NOT NULL, source TEXT NOT NULL, at INTEGER NOT NULL, synced INTEGER NOT NULL DEFAULT 0, UNIQUE (session_id, email));
-- meeting requests and CVs on their way to the event's Google Sheet. The body is emptied once the Sheet has it
CREATE TABLE IF NOT EXISTS sheet_outbox (id TEXT PRIMARY KEY, kind TEXT NOT NULL, session_id TEXT NOT NULL, body TEXT NOT NULL,
  at INTEGER NOT NULL, sent INTEGER NOT NULL DEFAULT 0);
-- a CV already in Drive whose Sheet row is not written yet, so a retry does not upload it twice
CREATE TABLE IF NOT EXISTS sheet_file (id TEXT PRIMARY KEY, url TEXT NOT NULL, at INTEGER NOT NULL);
-- how the room used the companion, for the usage slide: what was used and how each chat turn ended. No message text,
-- except what the companion could not answer, which only the speaker reads
CREATE TABLE IF NOT EXISTS usage_log (id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL, kind TEXT NOT NULL,
  name TEXT NOT NULL, lang TEXT, ask TEXT, at INTEGER NOT NULL);
-- the demo store: each phone's cart, and the orders the Shop agent placed. Paid in demo credits; nothing ships
CREATE TABLE IF NOT EXISTS shop_cart (session_id TEXT NOT NULL, product_id TEXT NOT NULL, qty INTEGER NOT NULL,
  PRIMARY KEY (session_id, product_id));
CREATE TABLE IF NOT EXISTS shop_order (id TEXT PRIMARY KEY, session_id TEXT NOT NULL, items TEXT NOT NULL, total INTEGER NOT NULL,
  at INTEGER NOT NULL);
