// Parent screen (viewer). viewerToken and serverUrl come from YOUR server.
class ParentFragment : Fragment(R.layout.fragment_parent) {
    private lateinit var session: AbonehViewerSession

    override fun onViewCreated(v: View, s: Bundle?) {
        session = AbonehViewerSession(requireContext())
        session.attach(v.findViewById<AbonehVideoView>(R.id.video))
        viewLifecycleOwner.lifecycleScope.launch {
            val (url, token) = myApi.requestWatch(tripId)   // your server call
            session.join(url, token)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            session.hasVideo.collect { live -> v.findViewById<View>(R.id.waiting).isVisible = !live }
        }
    }
    override fun onDestroyView() { session.leave(); super.onDestroyView() }
}
