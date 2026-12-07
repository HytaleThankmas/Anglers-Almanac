CREATE TABLE aa_players (
    uuid uuid PRIMARY KEY,
    total_catches integer NOT NULL DEFAULT 0,
    legendary_catches integer NOT NULL DEFAULT 0
);

CREATE TABLE aa_catches (
    player_uuid uuid NOT NULL,
    fish_id text NOT NULL,
    count integer NOT NULL DEFAULT 0,
    PRIMARY KEY (player_uuid, fish_id)
);
