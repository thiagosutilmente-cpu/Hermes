package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Estado da telemetria de localização e velocidade do condutor.
 */
data class LocationSpeedState(
    val currentSpeedKmh: Double = 0.0,
    val isSafetyLockActive: Boolean = false, // true quando > 10.0 km/h (bloqueio da interface do app)
    val isNotificationsMuted: Boolean = false, // true quando > 10.0 km/h (silenciamento de notificações Heads-Up)
    val isMoving: Boolean = false, // true quando veículo está em movimento (> 2.0 km/h)
    val latitude: Double = -23.561684,
    val longitude: Double = -46.655981,
    val accuracyMeters: Float = 0f,
    val altitudeMeters: Double = 0.0,
    val bearingDegrees: Float = 0f,
    val isTracking: Boolean = false,
    val speedSource: String = "GPS Fused",
    val lastUpdateTimeMillis: Long = System.currentTimeMillis()
) {
    val calculatedSpeedKmh: Double get() = currentSpeedKmh
}

/**
 * [LocationService] utilizando [FusedLocationProviderClient] da Google Play Services.
 *
 * Responsável por:
 * 1. Rastrear em tempo real e em segundo plano a posição e velocidade do entregador.
 * 2. Operar como Foreground Service com notificação contínua e wake lock parcial de proteção.
 * 3. Ativar automaticamente a trava de segurança quando a velocidade ultrapassar o limiar configurado.
 * 4. Emitir avisos sonoros (TTS em português) e vibrações hápticas mesmo com o app minimizado no Waze ou com a tela apagada.
 */
class LocationService : Service(), TextToSpeech.OnInitListener {

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback

    private var lastValidLocation: Location? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var vibrator: Vibrator? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady: Boolean = false

    companion object {
        private const val TAG = "LocationService"
        const val NOTIFICATION_CHANNEL_ID = "channel_radar_speed_safety"
        const val NOTIFICATION_ID = 4001

        const val ACTION_START_LOCATION_TRACKING = "com.example.action.START_LOCATION_TRACKING"
        const val ACTION_STOP_LOCATION_TRACKING = "com.example.action.STOP_LOCATION_TRACKING"

        // Limiar crítico de segurança em km/h padrão (10 km/h: desativa automaticamente o aceite de ofertas)
        const val SAFETY_SPEED_LOCK_THRESHOLD_KMH = 10.0

        // Limiar configurado dinamicamente pelo entregador
        @Volatile
        var dynamicSafetySpeedThresholdKmh: Double = SAFETY_SPEED_LOCK_THRESHOLD_KMH

        // Fluxo de estado global acessível para a UI e Composables
        private val _globalLocationState = MutableStateFlow(LocationSpeedState())
        val globalLocationState: StateFlow<LocationSpeedState> = _globalLocationState.asStateFlow()

        /**
         * Inicia o serviço de localização em segundo plano (Foreground Service).
         */
        fun start(context: Context) {
            val intent = Intent(context, LocationService::class.java).apply {
                action = ACTION_START_LOCATION_TRACKING
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Falha ao iniciar LocationService em foreground", e)
            }
        }

        /**
         * Interrompe o serviço de localização em segundo plano.
         */
        fun stop(context: Context) {
            val intent = Intent(context, LocationService::class.java).apply {
                action = ACTION_STOP_LOCATION_TRACKING
            }
            try {
                context.startService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Falha ao parar LocationService", e)
            }
        }

        /**
         * Atualiza o limiar de velocidade para a trava de segurança e silenciamento de notificações.
         */
        fun updateSafetySpeedThreshold(thresholdKmh: Double) {
            dynamicSafetySpeedThresholdKmh = thresholdKmh
            val currentSpeed = _globalLocationState.value.currentSpeedKmh
            val isLock = currentSpeed > thresholdKmh
            LocalNotificationManager.isSpeedMuteActive = isLock
            if (_globalLocationState.value.isSafetyLockActive != isLock) {
                _globalLocationState.value = _globalLocationState.value.copy(
                    isSafetyLockActive = isLock,
                    isNotificationsMuted = isLock
                )
            }
            LocationForegroundService.updateTelemetry(
                LocationForegroundService.telemetryState.value.copy(
                    isSafetyLockActive = isLock
                )
            )
        }

        /**
         * Permite simular velocidade para fins de teste no emulador / modo de desenvolvimento.
         */
        fun updateSimulatedSpeed(speedKmh: Double, context: Context? = null) {
            val isLock = speedKmh > dynamicSafetySpeedThresholdKmh
            LocalNotificationManager.isSpeedMuteActive = isLock
            if (isLock && context != null) {
                LocalNotificationManager.cancelAllActiveOfferNotifications(context)
            }
            val newState = _globalLocationState.value.copy(
                currentSpeedKmh = speedKmh,
                isSafetyLockActive = isLock,
                isNotificationsMuted = isLock,
                isMoving = speedKmh > 2.0,
                speedSource = "Simulação Manual",
                lastUpdateTimeMillis = System.currentTimeMillis()
            )
            _globalLocationState.value = newState

            // Sincroniza com o LocationForegroundService (Android Auto e WebView)
            LocationForegroundService.updateTelemetry(
                LocationForegroundService.TelemetryData(
                    latitude = newState.latitude,
                    longitude = newState.longitude,
                    speedKmh = speedKmh,
                    accuracyMeters = newState.accuracyMeters,
                    isSafetyLockActive = isLock,
                    isRunning = true,
                    timestamp = System.currentTimeMillis()
                )
            )

            // Emite broadcast para receptores
            context?.let { ctx ->
                val broadcastIntent = Intent(LocationForegroundService.ACTION_LOCATION_BROADCAST).apply {
                    putExtra(LocationForegroundService.EXTRA_LATITUDE, newState.latitude)
                    putExtra(LocationForegroundService.EXTRA_LONGITUDE, newState.longitude)
                    putExtra(LocationForegroundService.EXTRA_SPEED_KMH, speedKmh)
                    putExtra(LocationForegroundService.EXTRA_ACCURACY, newState.accuracyMeters)
                    putExtra(LocationForegroundService.EXTRA_SAFETY_LOCK, isLock)
                }
                ctx.sendBroadcast(broadcastIntent)
            }
        }

        /**
         * Atualiza a telemetria do motorista recebida pelo RadarKeepAliveForegroundService.
         */
        fun updateLocationFromKeepAlive(location: Location, speedKmh: Double, context: Context? = null) {
            val isLock = speedKmh > dynamicSafetySpeedThresholdKmh
            LocalNotificationManager.isSpeedMuteActive = isLock
            val newState = _globalLocationState.value.copy(
                currentSpeedKmh = speedKmh,
                isSafetyLockActive = isLock,
                isNotificationsMuted = isLock,
                isMoving = speedKmh > 2.0,
                latitude = location.latitude,
                longitude = location.longitude,
                accuracyMeters = location.accuracy,
                altitudeMeters = location.altitude,
                bearingDegrees = location.bearing,
                isTracking = true,
                speedSource = if (location.hasSpeed()) "GPS Fused (KeepAlive)" else "Calculado Delta/Tempo",
                lastUpdateTimeMillis = System.currentTimeMillis()
            )
            _globalLocationState.value = newState

            // Sincroniza com o LocationForegroundService
            LocationForegroundService.updateTelemetry(
                LocationForegroundService.TelemetryData(
                    latitude = newState.latitude,
                    longitude = newState.longitude,
                    speedKmh = speedKmh,
                    accuracyMeters = newState.accuracyMeters,
                    isSafetyLockActive = isLock,
                    isRunning = true,
                    timestamp = System.currentTimeMillis()
                )
            )

            // Atualiza o radar comunitário de blitz se houver contexto
            context?.let { ctx ->
                try {
                    CrowdsourcedBlitzRadarManager.getInstance(ctx)
                        .updateLocationAndCheckProximity(location.latitude, location.longitude)
                } catch (e: Exception) {
                    Log.w(TAG, "Falha ao repassar GPS para CrowdsourcedBlitzRadarManager: ${e.message}")
                }
            }
        }

        /**
         * Calcula a distância geodésica em linha reta (em metros) entre dois pontos de coordenadas (WGS84).
         */
        fun calculateDistanceMeters(
            startLat: Double,
            startLng: Double,
            endLat: Double,
            endLng: Double
        ): Float {
            val results = FloatArray(1)
            Location.distanceBetween(startLat, startLng, endLat, endLng, results)
            return results[0]
        }

        /**
         * Calcula a distância geodésica convertida em quilômetros (com arredondamento a 2 casas decimais).
         */
        fun calculateDistanceKm(
            startLat: Double,
            startLng: Double,
            endLat: Double,
            endLng: Double
        ): Double {
            val meters = calculateDistanceMeters(startLat, startLng, endLat, endLng)
            return Math.round((meters / 1000.0) * 100.0) / 100.0
        }

        /**
         * Estima a distância real de condução veicular urbana (São Paulo / Corredores de Moto),
         * aplicando o fator Manhattan/Circuidade de malha viária (fator 1.25x a 1.35x sobre a geodésica).
         */
        fun estimateUrbanRouteKm(
            startLat: Double,
            startLng: Double,
            endLat: Double,
            endLng: Double,
            circuityFactor: Double = 1.28
        ): Double {
            val directKm = calculateDistanceKm(startLat, startLng, endLat, endLng)
            val roadDistance = directKm * circuityFactor
            return Math.round(roadDistance * 10.0) / 10.0
        }

        /**
         * Calcula a distância direta da posição GPS atual do entregador até o ponto de coleta.
         */
        fun calculateDistanceToPickupFromCurrent(
            pickupLat: Double,
            pickupLng: Double
        ): Double {
            val current = _globalLocationState.value
            return estimateUrbanRouteKm(current.latitude, current.longitude, pickupLat, pickupLng)
        }

        /**
         * Extrai a velocidade instantânea do hardware GPS Fused ou calcula a velocidade
         * com base no deslocamento métrico (delta distância) e tempo transcorrido (delta tempo).
         * Converte m/s para km/h (* 3.6).
         */
        fun calculateSpeedKmh(currentLocation: Location, previousLocation: Location? = null): Double {
            // 1. Se o hardware de localização reporta a velocidade nativa com precisão
            if (currentLocation.hasSpeed() && currentLocation.speed >= 0f) {
                val hwSpeedKmh = currentLocation.speed * 3.6
                return if (hwSpeedKmh < 1.2) 0.0 else Math.round(hwSpeedKmh * 10.0) / 10.0
            }

            // 2. Caso o sensor não forneça speed direto, computamos via deslocamento geodésico e delta t
            if (previousLocation != null && currentLocation.time > previousLocation.time) {
                val distanceMeters = currentLocation.distanceTo(previousLocation)
                val timeDeltaSeconds = (currentLocation.time - previousLocation.time) / 1000.0
                if (timeDeltaSeconds in 0.3..15.0) {
                    val speedMps = distanceMeters / timeDeltaSeconds
                    val calculatedKmh = speedMps * 3.6
                    return if (calculatedKmh < 1.5) 0.0 else Math.round(calculatedKmh.coerceIn(0.0, 180.0) * 10.0) / 10.0
                }
            }

            return 0.0
        }
    }

    inner class LocalBinder : Binder() {
        fun getService(): LocationService = this@LocationService
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "LocationService onCreate: Inicializando FusedLocationProviderClient")
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        // WakeLock para garantir execução de telemetria contínua com tela desligada
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadarCoordinator:LocationWakeLock")
            wakeLock?.setReferenceCounted(false)
            wakeLock?.acquire(6 * 60 * 60 * 1000L) // 6 horas max por sessão contínua
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao adquirir WakeLock", e)
        }

        // Inicialização do Vibrator para feedback tático de segurança
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vibratorManager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

        // Inicialização do TextToSpeech para avisos sonoros no capacete mesmo em segundo plano
        try {
            tts = TextToSpeech(applicationContext, this)
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao inicializar TTS no LocationService", e)
        }

        createNotificationChannel()
        setupLocationCallback()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale("pt", "BR"))
            if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                isTtsReady = true
                tts?.setSpeechRate(1.05f)
            }
        }
    }

    private fun speakAlert(text: String) {
        if (isTtsReady && tts != null) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "loc_safety_alert_${System.currentTimeMillis()}")
        }
    }

    private fun triggerVibrationAlert(isLock: Boolean) {
        try {
            if (isLock) {
                // Alerta tático de bloqueio em movimento: 2 pulsos fortes
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 150, 100, 250), -1))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(longArrayOf(0, 150, 100, 250), -1)
                }
            } else {
                // Desbloqueio e segurança: 1 pulso curto
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(80)
                }
            }
        } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_LOCATION_TRACKING) {
            stopLocationUpdates()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val hasLocation = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasLocation) {
            Log.w(TAG, "Permissão de localização ausente no Android 10+; encerrando LocationService com segurança.")
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildForegroundNotification(_globalLocationState.value)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Falha segura ao iniciar startForeground no LocationService: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        startLocationUpdates()
        return START_STICKY
    }

    /**
     * Configura o listener de retorno de posições do Fused Location.
     */
    private fun setupLocationCallback() {
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                val location = locationResult.lastLocation ?: return
                processNewLocation(location)
            }

            override fun onLocationAvailability(availability: com.google.android.gms.location.LocationAvailability) {
                if (!availability.isLocationAvailable) {
                    Log.w(TAG, "Sinal de GPS temporariamente indisponível no FusedLocationProviderClient.")
                }
            }
        }
    }

    /**
     * Processa a nova localização e calcula a velocidade precisa em km/h.
     */
    private fun processNewLocation(location: Location) {
        val previousLock = _globalLocationState.value.isSafetyLockActive
        val speedKmh = calculateSpeedKmh(location, lastValidLocation)
        val threshold = dynamicSafetySpeedThresholdKmh
        val unlockThreshold = (threshold - 1.5).coerceAtLeast(0.0)

        // Histerese de segurança anti-oscilação: ativa em >= threshold e destrava em <= unlockThreshold
        val isSafetyLockActive = when {
            speedKmh >= threshold -> true
            speedKmh <= unlockThreshold -> false
            else -> previousLock
        }
        val isMoving = speedKmh > 2.0
        val isNotificationsMuted = isSafetyLockActive

        val newState = LocationSpeedState(
            currentSpeedKmh = speedKmh,
            isSafetyLockActive = isSafetyLockActive,
            isNotificationsMuted = isNotificationsMuted,
            isMoving = isMoving,
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = location.accuracy,
            altitudeMeters = location.altitude,
            bearingDegrees = location.bearing,
            isTracking = true,
            speedSource = if (location.hasSpeed()) "GPS Fused (Hardware)" else "Calculado Delta/Tempo",
            lastUpdateTimeMillis = System.currentTimeMillis()
        )

        _globalLocationState.value = newState
        lastValidLocation = location

        // Atualiza a proximidade de blitz policiais e perigos no radar comunitário em segundo plano
        try {
            CrowdsourcedBlitzRadarManager.getInstance(applicationContext)
                .updateLocationAndCheckProximity(location.latitude, location.longitude)
        } catch (e: Exception) {
            Log.w(TAG, "Falha ao atualizar proximidade no CrowdsourcedBlitzRadarManager: ${e.message}")
        }

        // Sincroniza estado de telemetria global (Android Auto e WebView Cockpit)
        LocationForegroundService.updateTelemetry(
            LocationForegroundService.TelemetryData(
                latitude = location.latitude,
                longitude = location.longitude,
                speedKmh = speedKmh,
                accuracyMeters = location.accuracy,
                isSafetyLockActive = isSafetyLockActive,
                isRunning = true,
                timestamp = System.currentTimeMillis()
            )
        )

        // Transmite via broadcast para a WebView nativa e componentes externos desacoplados
        val broadcastIntent = Intent(LocationForegroundService.ACTION_LOCATION_BROADCAST).apply {
            putExtra(LocationForegroundService.EXTRA_LATITUDE, location.latitude)
            putExtra(LocationForegroundService.EXTRA_LONGITUDE, location.longitude)
            putExtra(LocationForegroundService.EXTRA_SPEED_KMH, speedKmh)
            putExtra(LocationForegroundService.EXTRA_ACCURACY, location.accuracy)
            putExtra(LocationForegroundService.EXTRA_SAFETY_LOCK, isSafetyLockActive)
        }
        sendBroadcast(broadcastIntent)

        // Atualiza silenciador de notificações globais e cancela flutuantes pendentes em movimento
        LocalNotificationManager.isSpeedMuteActive = isNotificationsMuted
        if (isNotificationsMuted) {
            LocalNotificationManager.cancelAllActiveOfferNotifications(applicationContext)
        }

        // Disparo de alertas sensoriais (Áudio TTS + Vibração Tática) quando a trava é ativada ou liberada
        if (previousLock != isSafetyLockActive) {
            val limit = threshold.toInt()
            triggerVibrationAlert(isSafetyLockActive)
            if (isSafetyLockActive) {
                speakAlert("Atenção: veículo em movimento acima de $limit por hora detectado por GPS. Trava de segurança ativada. Operação viva-voz habilitada.")
            } else {
                speakAlert("Velocidade abaixo de $limit por hora. Interface do aplicativo liberada.")
            }
        }

        // Avalia zonas de geofence de alta demanda
        try {
            GeofencingDemandManager.getInstance(applicationContext)
                .evaluateCurrentLocation(location.latitude, location.longitude)
        } catch (_: Exception) {}

        // Atualiza a notificação foreground quando houver alteração de telemetria
        updateNotification(newState)
    }

    /**
     * Inicia a requisição periódica de localização via FusedLocationProviderClient.
     */
    @SuppressLint("MissingPermission")
    fun startLocationUpdates() {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            Log.w(TAG, "Permissões de localização não concedidas. Aguardando autorização do usuário.")
            return
        }

        try {
            // Calibração tática anti-superaquecimento: 2.5s / 2m preserva bateria da moto sob o sol e evita thermal throttling
            val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2500L)
                .setMinUpdateIntervalMillis(1500L)
                .setMinUpdateDistanceMeters(2.0f)
                .setWaitForAccurateLocation(false)
                .build()

            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )

            _globalLocationState.value = _globalLocationState.value.copy(isTracking = true)
            Log.d(TAG, "FusedLocationProvider: Atualizações de velocidade iniciadas com sucesso.")
        } catch (e: SecurityException) {
            Log.e(TAG, "Permissão de localização ausente ao iniciar FusedLocationProvider", e)
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao solicitar atualizações no FusedLocationProviderClient", e)
        }
    }

    /**
     * Interrompe a requisição periódica de localização.
     */
    fun stopLocationUpdates() {
        try {
            fusedLocationClient.removeLocationUpdates(locationCallback)
            _globalLocationState.value = _globalLocationState.value.copy(isTracking = false)
            Log.d(TAG, "FusedLocationProvider: Atualizações de velocidade paralisadas.")
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao pausar FusedLocationProviderClient", e)
        }
    }

    /**
     * Constrói a notificação persistente de telemetria em segundo plano.
     */
    private fun buildForegroundNotification(state: LocationSpeedState): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val threshold = dynamicSafetySpeedThresholdKmh.toInt()
        val speedStr = String.format(Locale.GERMANY, "%.1f", state.currentSpeedKmh)
        
        val title = if (state.isSafetyLockActive) {
            "🔒 TRAVA DE SEGURANÇA ATIVA • $speedStr km/h"
        } else {
            "🟢 RADAR COCKPIT • $speedStr km/h"
        }

        val contentText = if (state.isSafetyLockActive) {
            "Modo Pilotagem (> $threshold km/h) • Toques bloqueados para segurança"
        } else {
            "Velocidade Segura (<= $threshold km/h) • GPS de Alta Precisão"
        }

        val bigText = if (state.isSafetyLockActive) {
            "Veículo em movimento a $speedStr km/h detectado por GPS.\nA interface de pedidos foi bloqueada automaticamente para sua segurança no trânsito.\nOperação 100% viva-voz via comandos de voz habilitada."
        } else {
            "Monitorando telemetria em tempo real.\nVelocidade atual: $speedStr km/h.\nInterface liberada para toques e visualização de ofertas."
        }

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                android.R.drawable.ic_menu_view,
                "Abrir Cockpit",
                pendingIntent
            )
            .build()
    }

    private fun updateNotification(state: LocationSpeedState) {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        notificationManager?.notify(NOTIFICATION_ID, buildForegroundNotification(state))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Radar Telemetria e Velocidade",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Monitora a velocidade do entregador para ativar a trava de segurança em condução."
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLocationUpdates()
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {}
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {}
        serviceScope.cancel()
        Log.d(TAG, "LocationService destruído.")
    }
}
