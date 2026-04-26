-- check_and_lock_many.lua
-- Atomically validates seat availability and acquires reservation locks for multiple seats.
--
-- KEYS[1]          = "show:{showId}:seats"            (seat status hash)
-- KEYS[2..N+1]     = "lock:show:{showId}:seat:{id}"   (per-seat lock keys)
-- ARGV[1]          = bookingReference                 (value stored in each lock key)
-- ARGV[2]          = ttlInSeconds                     (lock expiry / reservation window)
-- ARGV[3..N+2]     = seatId_i                         (hash fields to check, in the same order as lock keys)
--
-- Returns:
--   "OK"
--   "ERR:BOOKED:<seatId>"
--   "ERR:LOCKED:<seatId>"
--   "ERR:INVALID:<seatId>"

local seatsHashKey = KEYS[1]
local n = #KEYS - 1
local bookingRef = ARGV[1]
local ttl = tonumber(ARGV[2])

-- Step 1: Validate all seats are AVAILABLE (hash contains only AVAILABLE or BOOKED)
for i = 1, n do
  local seatId = ARGV[i + 2]
  local status = redis.call('HGET', seatsHashKey, seatId)
  if status == false then
    return 'ERR:INVALID:' .. seatId
  end
  if status == 'BOOKED' then
    return 'ERR:BOOKED:' .. seatId
  end
  if status ~= 'AVAILABLE' then
    return 'ERR:INVALID:' .. seatId
  end
end

-- Step 2: Acquire locks for all seats (with rollback on partial failure)
local lockedCount = 0
for i = 1, n do
  local lockKey = KEYS[i + 1]
  local seatId = ARGV[i + 2]
  local locked = redis.call('SET', lockKey, bookingRef, 'NX', 'EX', ttl)
  if not locked then
    -- rollback previously acquired locks and hash updates
    for j = 1, lockedCount do
      local prevLockKey = KEYS[j + 1]
      redis.call('DEL', prevLockKey)
    end
    return 'ERR:LOCKED:' .. seatId
  end
  lockedCount = lockedCount + 1
end

return 'OK'
