<?php
// Laravel/PHP backend example. Keep ABONEH_LIVE_KEY in .env on the server.
function abonehCall(string $path, array $body): array {
    $ch = curl_init(getenv('ABONEH_LIVE_URL') . $path);
    curl_setopt_array($ch, [
        CURLOPT_POST => true,
        CURLOPT_RETURNTRANSFER => true,
        CURLOPT_HTTPHEADER => ['content-type: application/json', 'x-api-key: ' . getenv('ABONEH_LIVE_KEY')],
        CURLOPT_POSTFIELDS => json_encode($body),
    ]);
    $res = curl_exec($ch);
    $code = curl_getinfo($ch, CURLINFO_HTTP_CODE);
    if ($code !== 200) throw new RuntimeException("$path -> $code $res");
    return json_decode($res, true);
}

// Parent taps "Watch live" (after you checked the parent may watch):
$r = abonehCall('/v1/watch-requests', [
    'trip_id' => 55, 'driver_id' => 'd1', 'viewer_id' => 'p9', 'student_id' => 's3',
]);
// send $r['viewer_token'] and $r['url'] to the parent's app

// Driver accepted: driver token for the driver's app
$d = abonehCall('/v1/token', ['trip_id' => 55, 'driver_id' => 'd1']);
