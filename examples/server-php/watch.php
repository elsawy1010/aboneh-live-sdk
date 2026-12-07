<?php
// Laravel/PHP backend example. Keep ABONEH_LIVE_KEY in .env on the server, never in the app.
function abonehCall(string $path, array $body = [], string $method = 'POST'): array {
    $url = getenv('ABONEH_LIVE_URL') . $path;
    if ($method === 'GET') $url .= '?' . http_build_query($body);
    $ch = curl_init($url);
    curl_setopt_array($ch, [
        CURLOPT_CUSTOMREQUEST => $method,
        CURLOPT_RETURNTRANSFER => true,
        CURLOPT_HTTPHEADER => ['content-type: application/json', 'x-api-key: ' . getenv('ABONEH_LIVE_KEY')],
    ]);
    if ($method !== 'GET') curl_setopt($ch, CURLOPT_POSTFIELDS, json_encode($body));
    $res = curl_exec($ch);
    $code = curl_getinfo($ch, CURLINFO_HTTP_CODE);
    if ($code !== 200) throw new RuntimeException("$path -> $code $res");
    return json_decode($res, true);
}

// 1) A parent taps "Watch live" (after you checked the parent may watch this trip).
//    max_minutes = how long THIS parent may watch: 0.5-240, 0.5 = 30 seconds, default 60.
//    Their countdown starts now, at token issuance, loading included.
$r = abonehCall('/v1/watch-requests', [
    'trip_id' => 55, 'driver_id' => 'd1', 'viewer_id' => 'p9', 'student_id' => 's3', 'max_minutes' => 20,
]);
// send $r['viewer_token'], $r['url'] and the session fields to the parent's app

// 2) The driver accepted: driver token for the driver's app. No time cap on the driver session.
$d = abonehCall('/v1/token', ['trip_id' => 55, 'driver_id' => 'd1', 'name' => 'Ahmed']);

// 3) Is a session still running? No viewer_id: the driver session. With it: that parent's session.
$driverSession = abonehCall('/v1/sessions/info', ['trip_id' => 55], 'GET');
$mySession     = abonehCall('/v1/sessions/info', ['trip_id' => 55, 'viewer_id' => 'p9'], 'GET');

// 4) A parent left: only their session ends.
abonehCall('/v1/sessions/end', ['trip_id' => 55, 'viewer_id' => 'p9', 'reason' => 'parent-left']);

// 5) The driver finished the trip: the room goes for everyone.
abonehCall('/v1/sessions/end', ['trip_id' => 55, 'reason' => 'driver-finished']);
