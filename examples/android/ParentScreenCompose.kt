// Parent screen (viewer), Compose. url and token come from YOUR server (createWatchRequest).
@Composable
fun ParentLiveScreen(tripId: String, onToken: suspend (String) -> Pair<String, String>) {
    val session = rememberAbonehViewerSession()   // leaves the room when this leaves composition
    val state by session.stateAsState()
    val hasVideo by session.hasVideoAsState()
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        AbonehViewerSurface(
            session = session,
            modifier = Modifier.fillMaxWidth().aspectRatio(0.75f),
        ) {
            Text("Waiting for the driver to start...")
        }
        Text("state: $state, video: $hasVideo, people: ${session.participantsAsState().value}")
        Button(onClick = {
            scope.launch {
                val (url, token) = onToken(tripId)   // your server -> createWatchRequest
                session.join(url, token)
            }
        }) { Text("Watch") }
        Button(onClick = { session.leave() }) { Text("Leave") }
    }
}
