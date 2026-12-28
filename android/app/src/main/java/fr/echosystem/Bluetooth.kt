package fr.echosystem

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import java.net.InetAddress
import java.net.Socket
import java.net.SocketAddress
import java.util.UUID
import javax.net.SocketFactory

/** Où en est le Bluetooth entre ce téléphone et le PC. Le PC tient aussi le rôle de kit mains libres pour le son des appels : pc/mainslibres. */
@SuppressLint("MissingPermission") // etat() regarde l'autorisation avant tout le reste
object Bluetooth {
    enum class Etat { ABSENT, INTERDIT, ETEINT, A_APPAIRER, PRET }

    /** Le même que serviceBT dans pc/bluetooth_windows.go. */
    private val SERVICE: UUID = UUID.fromString("6f3a1c52-8e0d-4b7a-9c41-2d5be7a0f913")
    val PERMISSION = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()

    /** L'essai automatique remplace le canal Bluetooth par une prise réseau : l'émulateur n'a pas de PC à portée. */
    var simulee: (() -> Socket)? = null

    private fun radio(ctx: Context) = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    /** ABSENT : pas de Bluetooth, ou un PC qui n'a pas dit son adresse. */
    fun etat(ctx: Context): Etat {
        val radio = radio(ctx)
        return when {
            radio == null || Reglages.bt(ctx) == null -> Etat.ABSENT
            !ctx.permis(*PERMISSION) -> Etat.INTERDIT
            !radio.isEnabled -> Etat.ETEINT
            pc(ctx)?.bondState != BluetoothDevice.BOND_BONDED -> Etat.A_APPAIRER
            else -> Etat.PRET
        }
    }

    fun pc(ctx: Context): BluetoothDevice? = Reglages.bt(ctx)?.let { a -> runCatching { radio(ctx)?.getRemoteDevice(a.chunked(2).joinToString(":")) }.getOrNull() }

    /** De quoi ouvrir le canal du PC, ou null s'il manque quelque chose. Jamais d'appairage surprise : seulement s'il est déjà fait. */
    fun prises(ctx: Context): SocketFactory? {
        val ouvrir: () -> Socket = simulee.takeIf { BuildConfig.ESSAI } ?: if (etat(ctx) != Etat.PRET) return null else ({ Prise(pc(ctx)!!.createRfcommSocketToServiceRecord(SERVICE)) })
        return object : SocketFactory() {
            override fun createSocket() = ouvrir()
            override fun createSocket(h: String?, p: Int) = ouvrir()
            override fun createSocket(h: String?, p: Int, l: InetAddress?, lp: Int) = ouvrir()
            override fun createSocket(h: InetAddress?, p: Int) = ouvrir()
            override fun createSocket(h: InetAddress?, p: Int, l: InetAddress?, lp: Int) = ouvrir()
        }
    }

    /** Un canal Bluetooth qu'OkHttp prend pour une prise réseau. */
    private class Prise(private val b: BluetoothSocket) : Socket() {
        @Volatile private var fermee = false
        override fun connect(a: SocketAddress?) = b.connect()
        override fun connect(a: SocketAddress?, delai: Int) = b.connect()
        override fun getInputStream() = b.inputStream
        override fun getOutputStream() = b.outputStream
        override fun getInetAddress(): InetAddress = InetAddress.getLoopbackAddress()
        override fun isConnected() = b.isConnected
        override fun isClosed() = fermee
        override fun isInputShutdown() = fermee
        override fun isOutputShutdown() = fermee
        override fun setSoTimeout(t: Int) = Unit
        override fun getSoTimeout() = 0
        override fun close() { fermee = true; b.close() }
    }
}
