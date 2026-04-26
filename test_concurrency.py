import requests
import threading
import time
import uuid
import sys
import random
from concurrent.futures import ThreadPoolExecutor

BASE_URL = "http://localhost:8080/api/v1"

class BookingClient:
    def __init__(self, base_url):
        self.base_url = base_url

    def get_seats(self, show_id):
        return requests.get(f"{self.base_url}/shows/{show_id}/seats")

    def reserve(self, show_id, user_id, seat_ids):
        payload = {"showId": show_id, "userId": user_id, "showSeatIds": seat_ids}
        return requests.post(f"{self.base_url}/bookings/reserve", json=payload)

    def pay(self, booking_id):
        return requests.post(f"{self.base_url}/bookings/{booking_id}/pay")

def run_integrated_test(show_id):
    client = BookingClient(BASE_URL)
    num_users = random.randint(2, 5)
    
    # 1. Discovery
    print(f"\n{'='*70}")
    print(f"🎬 STARTING INTEGRATED COLLISION WORKFLOW (Users: {num_users})")
    print(f"{'='*70}")
    
    try:
        resp = client.get_seats(show_id)
        if resp.status_code != 200:
            print(f"❌ Setup Failed: Could not fetch seats (Status {resp.status_code})")
            return
            
        all_seats = resp.json().get('seats', [])
        available = [s['showSeatId'] for s in all_seats if s['status'] == 'AVAILABLE']
        
        if len(available) < num_users * 3: # 2 unique + 1 shared per user
            print(f"❌ Setup Failed: Need at least {num_users * 3} available seats. Found {len(available)}.")
            return

        # 2. Strategy: Every user gets 2 unique seats + 1 "Hot Seat" that everyone shares
        hot_seat = available[0]
        others = available[1:]
        random.shuffle(others)
        
        user_requests = []
        for i in range(num_users):
            user_id = f"User_{i+1}_{uuid.uuid4().hex[:4]}"
            # Take 2 unique seats from the shuffled list
            my_seats = [others.pop(), others.pop(), hot_seat]
            user_requests.append({"user_id": user_id, "seats": my_seats})
            print(f"👤 {user_id} planning to book: {my_seats}")

        print(f"🔥 HOT SEAT IDENTIFIED: {hot_seat} (All users will collide here)")
        print("-" * 70)

        # 3. Simultaneous Race
        barrier = threading.Barrier(num_users)
        results = []

        def attempt(req):
            barrier.wait()
            print(f"🚀 {req['user_id']} is firing reservation request...")
            try:
                r = client.reserve(show_id, req['user_id'], req['seats'])
                results.append({"user": req['user_id'], "status": r.status_code, "data": r.json() if r.status_code < 500 else r.text})
            except Exception as e:
                results.append({"user": req['user_id'], "status": "ERR", "data": str(e)})

        threads = [threading.Thread(target=attempt, args=(req,)) for req in user_requests]
        for t in threads: t.start()
        for t in threads: t.join()

        # 4. Evaluation
        print("-" * 70)
        successes = [r for r in results if r['status'] == 201]
        failures = [r for r in results if r['status'] != 201]

        for r in successes:
            print(f"✅ {r['user']} RESERVED successfully! (Booking: {r['data']['bookingId']})")
        for r in failures:
            print(f"❌ {r['user']} FAILED: {r['data']}")

        if len(successes) != 1:
            print(f"\n‼️  CONCURRENCY FAILURE: {len(successes)} users acquired the same hot seat!")
            return

        # 5. Lifecycle Completion
        winner = successes[0]
        booking_id = winner['data']['bookingId']
        print("-" * 70)
        print(f"💰 {winner['user']} moving to PAYMENT for Booking: {booking_id}")
        
        pay_resp = client.pay(booking_id)
        if pay_resp.status_code != 200:
            print(f"⚠️  {winner['user']} payment failed (Simulated). Retrying once...")
            pay_resp = client.pay(booking_id)

        final = pay_resp.json()
        print(f"🏁 Final Status for {winner['user']}: {final['status']}")
        
        if final['status'] == 'CONFIRMED':
            print(f"✨ SUCCESS: {winner['user']} completed the journey and secured the seats.")
        else:
            print(f"💀 THE JOURNEY ENDED: {winner['user']} booking resulted in {final['status']}.")
        print(f"{'='*70}\n")
    except Exception as e:
        print(f"❌ Critical Script Error: {e}")

if __name__ == "__main__":
    run_integrated_test(1)
