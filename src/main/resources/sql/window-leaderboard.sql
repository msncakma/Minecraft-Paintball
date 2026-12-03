WITH totals AS (
    SELECT r.player_uuid, SUM(r.games) AS rounds, SUM(r.wins) AS wins,
           SUM(r.kills) AS kills, SUM(r.deaths) AS deaths
    FROM pb_round_results r JOIN pb_rounds e ON e.id = r.event_id
    WHERE e.ended_utc >= ? AND e.ended_utc < ?
      AND (? IS NULL OR e.mode = ?)
      AND (? IS NULL OR e.arena = ?)
    GROUP BY r.player_uuid
)
SELECT RANK() OVER (ORDER BY kills DESC, deaths ASC) AS place, totals.*
FROM totals
ORDER BY place, player_uuid
