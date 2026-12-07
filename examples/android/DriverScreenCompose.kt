// Driver screen, Compose. Ask for the CAMERA permission first, then start.
@Composable
fun DriverLiveScreen(tripId: String, onToken: suspend (String) -> Pair<String, String>) {
    val session = rememberAbonehDriverSession()   // stops the broadcast when this leaves composition
    val state by session.stateAsState()
    val viewers by session.viewersAsState()
    val front by session.frontCameraAsState()
    val scope = rememberCoroutineScope()

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scope.launch {
                val (url, token) = onToken(tripId)    // your server -> createDriverToken
                session.start(url, token, frontCamera = true)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        AbonehDriverPreview(session, Modifier.fillMaxWidth().aspectRatio(0.75f))
        Text("state: $state, watching: $viewers, front camera: $front")
        Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Start") }
        Button(onClick = { session.switchCamera() }) { Text("Front / back") }
        Button(onClick = { session.stop() }) { Text("Stop") }
    }
}
