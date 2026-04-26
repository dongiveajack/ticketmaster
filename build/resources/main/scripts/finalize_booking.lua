-- finalize_booking.lua
-- Atomically finalizes a booking:
-- 1) verifies all locks exist and match bookingReference
-- 2) deletes lock keys
-- 3) marks seats BOOKED in the show seats hash
--
-- KEYS[1]      = "show:{showId}:seats"            (seat status hash, AVAILABLE/BOOKED)
-- KEYS[2..N+1] = "lock:show:{showId}:seat:{id}"   (per-seat lock keys, value=bookingReference)
-- ARGV[1]      = bookingReference
-- ARGV[2..N+1] = seatId_i (same order as lock keys)
--
-- Returns:
--   "OK"
--   "ERR:EXPIRED:<seatId>"   (missing/mismatched lock)
--   "ERR:INVALID:<seatId>"   (seat field missing in hash)

local seatsHashKey = KEYS[1]
local n = #KEYS - 1
local bookingRef = ARGV[1]

-- Step 1: verify all locks exist and match bookingRef
for i = 1, n do
  local lockKey = KEYS[i + 1]
  local seatId = ARGV[i + 1]
  local current = redis.call('GET', lockKey)
  if current == false or current ~= bookingRef then
    return 'ERR:EXPIRED:' .. seatId
  end
end

-- Step 2: verify seat fields exist in hash
for i = 1, n do
  local seatId = ARGV[i + 1]
  local status = redis.call('HGET', seatsHashKey, seatId)
  if status == false then
    return 'ERR:INVALID:' .. seatId
  end
end

-- Step 3: delete locks and mark seats BOOKED
for i = 1, n do
  local lockKey = KEYS[i + 1]
  local seatId = ARGV[i + 1]
  redis.call('DEL', lockKey)
  redis.call('HSET', seatsHashKey, seatId, 'BOOKED')
end

return 'OK'

