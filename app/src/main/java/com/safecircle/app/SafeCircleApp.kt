package com.safecircle.app

import android.app.Application
import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.safecircle.app.data.FakeCallSettings
import com.safecircle.app.data.JourneyManager
import com.safecircle.app.data.LocationSharing
import com.safecircle.app.data.SavedPlaces
import com.safecircle.app.data.Settings
import com.safecircle.app.data.repo.AlertRepository
import com.safecircle.app.data.repo.AuthRepository
import com.safecircle.app.data.repo.ContactRepository
import com.safecircle.app.data.repo.GroupRepository
import com.safecircle.app.data.repo.LocationRepository
import com.safecircle.app.service.Notifications
import com.safecircle.app.sos.SosManager

class SafeCircleApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifications.createChannels(this)
    }
}

/**
 * Manual dependency injection: every shared object is created once here.
 * (Bigger apps use Hilt for this; doing it by hand first shows what Hilt automates.)
 */
class AppContainer(context: Context) {
    private val firebaseAuth = FirebaseAuth.getInstance()
    private val firestore = FirebaseFirestore.getInstance()

    val settings = Settings(context)
    val auth = AuthRepository(firebaseAuth, firestore)
    val groups = GroupRepository(firestore)
    val contacts = ContactRepository(firestore)
    val alerts = AlertRepository(firestore)
    val locations = LocationRepository(context, firestore)
    val sharing = LocationSharing()
    val sos = SosManager(context, auth, groups, locations, sharing, contacts, alerts)
    val places = SavedPlaces(context)
    val journeys = JourneyManager(context, auth, groups, locations, sharing, alerts)
    val fakeCalls = FakeCallSettings(context)
}
