ALTER TABLE payment_request
    ADD COLUMN purchase_id uuid,
    ADD COLUMN tab_requested boolean NOT NULL DEFAULT false,
    ADD COLUMN tab_cancel_requested boolean NOT NULL DEFAULT false,
    ADD COLUMN tab_create_started boolean NOT NULL DEFAULT false,
    ADD COLUMN tab_lookup_after timestamptz NOT NULL DEFAULT '-infinity';

CREATE INDEX payment_request_purchase ON payment_request (purchase_id) WHERE purchase_id IS NOT NULL;
CREATE INDEX payment_request_buyer_tabs ON payment_request (discord_id)
    WHERE tab_cancelled IS NULL AND (bunq_tab_id IS NOT NULL OR tab_create_started);
CREATE INDEX payment_request_tab_work ON payment_request (created, id)
    WHERE tab_cancelled IS NULL AND (tab_requested OR bunq_tab_id IS NOT NULL OR tab_create_started);

CREATE TABLE payment_offer (
    id uuid PRIMARY KEY,
    discord_id varchar(32) NOT NULL REFERENCES discord_user (discord_id) ON DELETE CASCADE,
    days integer NOT NULL CHECK (days > 0),
    price_cents integer NOT NULL CHECK (price_cents > 0),
    donation_cents integer NOT NULL CHECK (donation_cents >= 0),
    donating boolean NOT NULL,
    revision integer NOT NULL DEFAULT 0,
    expires timestamptz NOT NULL DEFAULT now() + interval '15 minutes',
    withdrawn boolean NOT NULL DEFAULT false
);

CREATE INDEX payment_offer_buyer ON payment_offer (discord_id) WHERE NOT withdrawn;
GRANT SELECT, INSERT, UPDATE, DELETE ON payment_offer TO ${role_discord_bot};

CREATE TABLE payment_extra_tab (
    id bigint PRIMARY KEY,
    payment uuid NOT NULL REFERENCES payment_request (id) ON DELETE CASCADE,
    closed timestamptz
);

CREATE INDEX payment_extra_tab_pending ON payment_extra_tab (payment) WHERE closed IS NULL;
GRANT SELECT, INSERT, UPDATE ON payment_extra_tab TO ${role_steward_ui};

-- Adopt identities recorded in the old inbox, including tabs whose request closed before attachment.
UPDATE payment_request p
SET bunq_tab_id = known.tab
FROM (
    SELECT DISTINCT ON (t.payment) t.payment, t.tab
    FROM bank_open_tab t JOIN bank_inbox i ON i.id = t.request
    WHERE t.tab IS NOT NULL AND i.status = 'DONE'
    ORDER BY t.payment, t.request DESC
) known
WHERE known.payment = p.id AND p.bunq_tab_id IS NULL;

INSERT INTO payment_extra_tab (id, payment)
SELECT DISTINCT ON (t.tab) t.tab, t.payment
FROM bank_open_tab t JOIN bank_inbox i ON i.id = t.request JOIN payment_request p ON p.id = t.payment
WHERE t.tab <> p.bunq_tab_id AND i.status = 'DONE'
ORDER BY t.tab, t.request DESC;

UPDATE payment_request p
SET tab_create_started = true
WHERE p.bunq_tab_id IS NULL AND EXISTS (
    SELECT 1 FROM bank_open_tab t JOIN bank_inbox i ON i.id = t.request
    WHERE t.payment = p.id AND (
        i.status = 'RUNNING' OR
        (i.status = 'FAILED' AND coalesce(p.tab_refusal, 'UNKNOWN') IN ('UNKNOWN', 'UNREACHABLE', 'BUNQ_ERROR'))
    )
);

UPDATE payment_request p
SET tab_requested = true
WHERE p.status = 'OPEN' AND EXISTS (
    SELECT 1 FROM bank_open_tab t JOIN bank_inbox i ON i.id = t.request
    WHERE t.payment = p.id AND i.status = 'PENDING'
);

UPDATE payment_request
SET expires = least(expires, created + interval '24 hours')
WHERE status = 'OPEN';

UPDATE payment_request p
SET tab_cancel_requested = true
WHERE p.status <> 'OPEN' AND p.tab_cancelled IS NULL AND EXISTS (
    SELECT 1 FROM bank_cancel_tab t JOIN bank_inbox i ON i.id = t.request
    WHERE t.payment = p.id AND i.status <> 'DONE'
);
