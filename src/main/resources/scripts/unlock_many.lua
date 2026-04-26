-- unlock_many.lua
-- Best-effort unlock multiple seats, guarded by bookingReference.
--
-- KEYS[1]          = "show:{showId}:seats"            (seat status hash)
-- KEYS[2..N+1]     = "lock:show:{showId}:seat:{id}"   (per-seat lock keys)
-- ARGV[1]          = bookingReference
-- ARGV[2..N+1]     = seatId_i                         (hash fields to update, same order as lock keys)
--
-- Returns:
--   "OK"

local seatsHashKey = KEYS[1]
local n = #KEYS - 1
local bookingRef = ARGV[1]

for i = 1, n do
  local lockKey = KEYS[i + 1]
  local seatId = ARGV[i + 1]
  local current = redis.call('GET', lockKey)
  if current == bookingRef then
    redis.call('DEL', lockKey)
  end
end

return 'OK'
