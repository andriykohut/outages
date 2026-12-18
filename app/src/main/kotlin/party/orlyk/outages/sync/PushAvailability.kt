package party.orlyk.outages.sync

/** Whether this build has a Firebase project, which push needs; without one the app polls more often. */
fun interface PushAvailability {
    /** True when a FirebaseApp is initialised. Firebase Messaging must not be touched while this is false. */
    fun enabled(): Boolean
}
