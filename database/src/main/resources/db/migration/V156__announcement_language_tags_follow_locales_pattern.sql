-- Align announcement language-tag constraints with Locales.LANGUAGE_TAG_REGEX.
ALTER TABLE announcement_channel
    DROP CONSTRAINT announcement_channel_language_check,
    ADD CONSTRAINT announcement_channel_language_check
        CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$');

ALTER TABLE bot_post_announcement_target
    DROP CONSTRAINT bot_post_announcement_target_language_check,
    ADD CONSTRAINT bot_post_announcement_target_language_check
        CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$');
