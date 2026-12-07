package io.github.lootfinder

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject

internal object RemotePush {
    fun init(context:Context) {runCatching {
        if(FirebaseApp.getApps(context).isEmpty()) {
            val config=JSONObject(context.assets.open("fcm-config.json").bufferedReader().use {it.readText()})
            FirebaseApp.initializeApp(context,FirebaseOptions.Builder().setApplicationId(config.getString("applicationId")).setApiKey(config.getString("apiKey")).setGcmSenderId(config.getString("senderId")).setProjectId(config.getString("projectId")).build())
        }
        FirebaseMessaging.getInstance().token.addOnSuccessListener {token->RemoteHub.pushToken(token)}
    }}
}
class RemotePushService:FirebaseMessagingService() {
    override fun onNewToken(token:String){RemoteHub.init(this);RemoteHub.pushToken(token)}
    override fun onMessageReceived(message:RemoteMessage) {
        if(message.data["type"]!="reconnect")return
        val manager=getSystemService(android.app.NotificationManager::class.java)
        if(!manager.areNotificationsEnabled())return
        manager.createNotificationChannel(android.app.NotificationChannel("remote-request","Yêu cầu điều khiển",android.app.NotificationManager.IMPORTANCE_DEFAULT))
        manager.notify(761,android.app.Notification.Builder(this,"remote-request").setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("Loot Finder").setContentText("Web đang yêu cầu kết nối thiết bị").setAutoCancel(true).build())
        RemoteHub.init(this);RemoteKeepAlive.start(this);RemoteHub.pushSync()
    }
}

class LootApplication:android.app.Application(){override fun onCreate(){super.onCreate();RemotePush.init(this)}}
