package ir.cipherconf.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * Local DNS-only VPN: routes only the virtual DNS server 10.7.0.1/32 into the TUN,
 * forwards UDP/53 payloads to the selected resolver, writes replies back.
 * All other traffic is untouched (not routed into the TUN).
 */
class DnsVpnService : VpnService() {
    companion object {
        const val ACTION_START = "ir.cipherconf.app.VPN_START"
        const val ACTION_STOP = "ir.cipherconf.app.VPN_STOP"
    }

    @Volatile private var running = false
    private var tun: ParcelFileDescriptor? = null
    private var thread: Thread? = null
    private val pool = Executors.newCachedThreadPool()
    private var resolverIp: InetAddress = InetAddress.getByName("1.1.1.1")
    private var resolverPort = 53

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopVpn(); return START_NOT_STICKY }
        val entry = intent?.getStringExtra("resolver") ?: "1.1.1.1"
        Thread {
            try {
                val host = entry.removePrefix("https://").substringBefore("/").substringBefore(":")
                resolverPort = entry.substringAfterLast(":", "53").toIntOrNull()?.takeIf { entry.contains(":") && !entry.startsWith("https://") } ?: 53
                resolverIp = InetAddress.getByName(host)
            } catch (e: Exception) {
                resolverIp = InetAddress.getByName("1.1.1.1"); resolverPort = 53
            }
            startVpn()
        }.start()
        return START_STICKY
    }

    private fun startVpn() {
        if (running) return
        try {
            val builder = Builder()
                .setSession("CipherConf DNS")
                .addAddress("10.7.0.2", 32)
                .addDnsServer("10.7.0.1")
                .addRoute("10.7.0.1", 32)
                .setMtu(1500)
                .setBlocking(true)
            try { builder.addDisallowedApplication(packageName) } catch (e: Exception) {}
            tun = builder.establish() ?: return
            running = true
            getSharedPreferences("cipherconf", MODE_PRIVATE).edit().putBoolean("vpnRunning", true).apply()
            startForegroundCompat()
            thread = Thread { loop() }.apply { isDaemon = true; start() }
        } catch (e: Exception) {
            stopVpn()
        }
    }

    private fun startForegroundCompat() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel("cipherconf-vpn", "CipherConf DNS", NotificationManager.IMPORTANCE_LOW))
            }
            val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val notif: Notification = Notification.Builder(this, "cipherconf-vpn")
                .setContentTitle("CipherConf DNS فعال است")
                .setContentText("درخواست‌های DNS از سرور انتخابی می‌گذرند")
                .setSmallIcon(R.drawable.ic_shield)
                .setContentIntent(pi)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(42, notif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(42, notif)
            }
        } catch (e: Exception) {}
    }

    private fun loop() {
        val fd = tun ?: return
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        while (running) {
            val n = try { input.read(buf) } catch (e: Exception) { break }
            if (n <= 0) continue
            val packet = buf.copyOf(n)
            pool.execute { handle(packet, output) }
        }
    }

    private fun handle(packet: ByteArray, output: FileOutputStream) {
        try {
            if (packet.size < 28) return
            val version = (packet[0].toInt() shr 4) and 0xF
            if (version != 4) return
            val ihl = (packet[0].toInt() and 0xF) * 4
            if (packet[9].toInt() != 17) return // UDP only
            val udpOff = ihl
            if (packet.size < udpOff + 8) return
            fun u16(o: Int) = ((packet[o].toInt() and 255) shl 8) or (packet[o + 1].toInt() and 255)
            val dstPort = u16(udpOff + 2)
            if (dstPort != 53) return
            val dnsPayload = packet.copyOfRange(udpOff + 8, packet.size)
            val socket = DatagramSocket()
            try {
                protect(socket)
                socket.soTimeout = 5000
                socket.send(DatagramPacket(dnsPayload, dnsPayload.size, resolverIp, resolverPort))
                val rbuf = ByteArray(4096)
                val resp = DatagramPacket(rbuf, rbuf.size)
                socket.receive(resp)
                val reply = buildReply(packet, ihl, rbuf.copyOf(resp.length))
                synchronized(output) { output.write(reply) }
            } finally {
                try { socket.close() } catch (e: Exception) {}
            }
        } catch (e: Exception) {}
    }

    private fun buildReply(orig: ByteArray, ihl: Int, dns: ByteArray): ByteArray {
        val total = ihl + 8 + dns.size
        val out = ByteArray(total)
        System.arraycopy(orig, 0, out, 0, ihl)
        // swap src/dst IP
        System.arraycopy(orig, 12, out, 16, 4)
        System.arraycopy(orig, 16, out, 12, 4)
        // total length
        out[2] = (total shr 8).toByte(); out[3] = (total and 255).toByte()
        // IP checksum recompute
        out[10] = 0; out[11] = 0
        var sum = 0
        var i = 0
        while (i < ihl) {
            sum += ((out[i].toInt() and 255) shl 8) or (out[i + 1].toInt() and 255)
            i += 2
        }
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        val cksum = sum.inv() and 0xFFFF
        out[10] = (cksum shr 8).toByte(); out[11] = (cksum and 255).toByte()
        // UDP header: swap ports
        val udpOff = ihl
        out[udpOff] = orig[udpOff + 2]; out[udpOff + 1] = orig[udpOff + 3]
        out[udpOff + 2] = orig[udpOff]; out[udpOff + 3] = orig[udpOff + 1]
        val udpLen = 8 + dns.size
        out[udpOff + 4] = (udpLen shr 8).toByte(); out[udpOff + 5] = (udpLen and 255).toByte()
        out[udpOff + 6] = 0; out[udpOff + 7] = 0 // UDP checksum 0 (allowed for IPv4)
        System.arraycopy(dns, 0, out, udpOff + 8, dns.size)
        return out
    }

    private fun stopVpn() {
        running = false
        try { tun?.close() } catch (e: Exception) {}
        tun = null
        getSharedPreferences("cipherconf", MODE_PRIVATE).edit().putBoolean("vpnRunning", false).apply()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) {}
        stopSelf()
    }

    override fun onRevoke() { stopVpn(); super.onRevoke() }
    override fun onDestroy() { running = false; try { tun?.close() } catch (e: Exception) {}; super.onDestroy() }
}
