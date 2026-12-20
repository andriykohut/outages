package party.orlyk.outages.sync

/** Whether this device and build can use push; without it the app polls more often. */
fun interface PushAvailability {
    /** True when a FirebaseApp is initialised and Google Play Services is available. Firebase Messaging must not be touched while this is false. */
    fun enabled(): Boolean
}
