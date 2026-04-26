import urllib.request
import urllib.error
import json
import time

base_url = "http://localhost:8080/api/v1"

def print_result(name, passed, details=""):
    status = "✅ PASS" if passed else "❌ FAIL"
    print(f"{status} - {name} {details}")

def make_request(url, method="GET", payload=None):
    req = urllib.request.Request(url, method=method)
    if payload:
        data = json.dumps(payload).encode('utf-8')
        req.add_header('Content-Type', 'application/json')
        req.data = data
    
    try:
        with urllib.request.urlopen(req) as response:
            status_code = response.getcode()
            body = response.read().decode('utf-8')
            return status_code, json.loads(body) if body else {}
    except urllib.error.HTTPError as e:
        body = e.read().decode('utf-8')
        try:
            return e.code, json.loads(body) if body else {}
        except:
            return e.code, {"error": body}
    except Exception as e:
        return 0, str(e)

print("Waiting for application to start...")
for i in range(30):
    status, _ = make_request(f"{base_url}/shows/1/seats")
    if status == 200:
        print("Application is up!")
        break
    time.sleep(4)
else:
    print("Application didn't start in time.")
    exit(1)

# Test 1: Fetch Available Seats
status, data = make_request(f"{base_url}/shows/1/seats")
passed = status == 200 and 'seats' in data and len(data['seats']) == 50
print_result("Fetch Seats (initial)", passed)

seats = data['seats']
available_seat_id_1 = seats[0]['showSeatId']
available_seat_id_2 = seats[1]['showSeatId']
available_seat_id_3 = seats[2]['showSeatId']

# Test 2: Valid Reservation
payload = {
    "showId": 1,
    "userId": "user-123",
    "showSeatIds": [available_seat_id_1, available_seat_id_2]
}
status1, data1 = make_request(f"{base_url}/bookings/reserve", "POST", payload)
passed = status1 == 201
print_result("Reserve 2 seats successfully", passed, f"Status: {status1}")
booking_id_1 = data1.get('bookingId')

# Verify they show as LOCKED
status, data = make_request(f"{base_url}/shows/1/seats")
locked_seats = [s for s in data['seats'] if s['status'] == 'LOCKED']
passed = len(locked_seats) == 2
print_result("Seats marked as LOCKED in API after reservation", passed)

# Test 3: Concurrent Reservation Conflict
payload2 = {
    "showId": 1,
    "userId": "user-456",
    "showSeatIds": [available_seat_id_1, available_seat_id_3]
}
status2, data2 = make_request(f"{base_url}/bookings/reserve", "POST", payload2)
passed = status2 == 409
print_result("Concurrent Reservation Conflict", passed, f"Status: {status2}, expected 409")

# Test 4: Maximum Seats Validation
payload3 = {
    "showId": 1,
    "userId": "user-789",
    "showSeatIds": [seats[i]['showSeatId'] for i in range(10, 18)] # 8 seats
}
status3, data3 = make_request(f"{base_url}/bookings/reserve", "POST", payload3)
passed = status3 == 400
print_result("Max seats validation (reject > 6)", passed, f"Status: {status3}, expected 400")

# Test 5: Successful Payment
payment_success = False
for _ in range(5):
    if booking_id_1:
        status4, data4 = make_request(f"{base_url}/bookings/{booking_id_1}/pay", "POST")
        if status4 == 200:
            payment_success = True
            break
        elif status4 == 400: # mocked failure
            time.sleep(1)
            status1, data1 = make_request(f"{base_url}/bookings/reserve", "POST", payload)
            booking_id_1 = data1.get('bookingId')
            
print_result("Successful Payment", payment_success)

# Verify they show as BOOKED
status, data = make_request(f"{base_url}/shows/1/seats")
booked_seats = [s for s in data['seats'] if s['status'] == 'BOOKED']
passed = len(booked_seats) == 2
print_result("Seats marked as BOOKED in API after payment", passed)

# Test 6: Reserving already booked seats
payload_booked = {
    "showId": 1,
    "userId": "user-xyz",
    "showSeatIds": [available_seat_id_1]
}
status5, data5 = make_request(f"{base_url}/bookings/reserve", "POST", payload_booked)
passed = status5 == 409
print_result("Reserve already BOOKED seat", passed, f"Status: {status5}, expected 409")
