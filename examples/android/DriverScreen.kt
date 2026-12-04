// Driver screen. Ask for the CAMERA permission first, then start.
class DriverFragment : Fragment(R.layout.fragment_driver) {
    private lateinit var session: AbonehDriverSession

    override fun onViewCreated(v: View, s: Bundle?) {
        session = AbonehDriverSession(requireContext())
        session.attachPreview(v.findViewById<AbonehVideoView>(R.id.preview))
        v.findViewById<View>(R.id.start).setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val (url, token) = myApi.driverToken(tripId)   // your server call
                session.start(url, token, frontCamera = true)
            }
        }
        v.findViewById<View>(R.id.flip).setOnClickListener { session.switchCamera() }
        v.findViewById<View>(R.id.stop).setOnClickListener { session.stop() }
    }
    override fun onDestroyView() { session.stop(); super.onDestroyView() }
}
