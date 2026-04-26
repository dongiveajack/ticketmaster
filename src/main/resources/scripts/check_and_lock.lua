-- check_and_lock.lua
-- Atomically validates seat availability and acquires a reservation lock.
--
-- KEYS[1] = "show:{showId}:seats"           (seat status hash)
-- KEYS[2] = "lock:show:{showId}:seat:{id}"  (per-seat lock key)
-- ARGV[1] = seatId                          (hash field to check)
-- ARGV[2] = bookingReference                (value stored in the lock)
-- ARGV[3] = ttlInSeconds                    (lock expiry / reservation window)
--
-- Returns:
--   1  = Success: seat was AVAILABLE, lock acquired, hash updated to LOCKED
--  -1  = Seat is permanently BOOKED
--  -2  = Seat is currently LOCKED by another user
--  -3  = Seat status is not AVAILABLE (unknown/invalid state)

-- Step 1: Read the seat status from the hash
local status = redis.call('HGET', KEYS[1], ARGV[1])

-- Step 2: Reject if the seat is not in an AVAILABLE state
if status == false then
    -- Hash field missing — treat as invalid seat
    return -3
end

if status == 'BOOKED' then
    return -1
end

if status ~= 'AVAILABLE' then
    -- LOCKED or any other non-bookable state
    return -2
end

-- Step 3: Seat is AVAILABLE — try to acquire the lock (SETNX with TTL)
local locked = redis.call('SET', KEYS[2], ARGV[2], 'NX', 'EX', tonumber(ARGV[3]))
if not locked then
    -- Another thread acquired the lock between our hash check and this SETNX.
    -- Extremely narrow race window but handled correctly.
    return -2
end

-- Step 4: Lock acquired — update the hash to reflect LOCKED status
redis.call('HSET', KEYS[1], ARGV[1], 'LOCKED')

return 1
