package io.github.lootfinder

import android.app.*
import android.content.*
import android.os.Build
import android.os.UserManager

/** User-enabled foreground lifetime; Accessibility still owns screenshot/gesture privileges. */
class RemoteKeepAlive:Service() {
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(!enabled(this)||!getSystemService(UserManager::class.java).isUserUnlocked){stopSelf();return START_NOT_STICKY}
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("remote_connection","Kết nối quản trị",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,0,Intent(this,ScriptActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(this,"remote_connection").setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Loot Finder · Duy trì kết nối").setContentText("Nhận lệnh từ website; chạm để mở ứng dụng.")
            .setContentIntent(open).setOngoing(true).build()
        startForeground(3101,notification)
        RemoteHub.init(this)
        return START_STICKY
    }
    companion object {
        fun enabled(context:Context)=context.getSharedPreferences("remote_lifetime",0).getBoolean("enabled",false)
        fun set(context:Context,value:Boolean) {
            context.getSharedPreferences("remote_lifetime",0).edit().putBoolean("enabled",value).commit()
            if(value)start(context)else context.stopService(Intent(context,RemoteKeepAlive::class.java))
        }
        fun start(context:Context) {
            if(!enabled(context))return
            runCatching {context.startForegroundService(Intent(context,RemoteKeepAlive::class.java))}.onFailure {
                android.util.Log.w("LootRemote","Không khởi động được dịch vụ nền",it)
            }
        }
    }
}

class RemoteRestoreReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if(!context.getSystemService(UserManager::class.java).isUserUnlocked)return
        if(intent.action in setOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_USER_UNLOCKED,Intent.ACTION_MY_PACKAGE_REPLACED)){
            RemoteHub.init(context);RemoteKeepAlive.start(context)
        }
    }
}
