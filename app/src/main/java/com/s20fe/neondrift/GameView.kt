package com.s20fe.neondrift

import android.content.Context
import android.graphics.*
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class GameView(context: Context) : SurfaceView(context), Runnable, SensorEventListener {

    private var thread: Thread? = null
    @Volatile private var isPlaying = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val surfaceHolder: SurfaceHolder = holder

    // Sensor & Haptics
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
        vm.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    // Input state
    private var tiltX = 0f
    private var tiltY = 0f
    private var gyroZ = 0f
    private var isBoosting = false

    // Screen & FPS tracking
    private var screenW = 1080f
    private var screenH = 2400f
    private var lastFrameTime = 0L
    private var fps = 0
    private var frameCount = 0
    private var fpsTimer = 0L

    // Game entities
    private var playerX = 540f
    private var playerY = 1900f
    private val playerRadius = 34f
    private var score = 0
    private var highScore = 0
    private var energy = 100f
    private var isGameOver = false
    private var speedMultiplier = 1f

    data class Star(var x: Float, var y: Float, var z: Float)
    data class Entity(var x: Float, var y: Float, var radius: Float, var speed: Float, var isOrb: Boolean)
    data class Particle(var x: Float, var y: Float, var vx: Float, var vy: Float, var alpha: Int, var color: Int)

    private val stars = mutableListOf<Star>()
    private val entities = mutableListOf<Entity>()
    private val particles = mutableListOf<Particle>()
    private var spawnTimer = 0f

    init {
        for (i in 0..70) {
            stars.add(Star(Random.nextFloat() * 1080f, Random.nextFloat() * 2400f, Random.nextFloat() * 2.5f + 0.5f))
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        screenW = w.toFloat()
        screenH = h.toFloat()
        playerX = screenW / 2f
        playerY = screenH * 0.8f
    }

    override fun run() {
        lastFrameTime = System.nanoTime()
        fpsTimer = System.currentTimeMillis()

        while (isPlaying) {
            if (!surfaceHolder.surface.isValid) continue

            val now = System.nanoTime()
            val dt = ((now - lastFrameTime) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrameTime = now

            update(dt)
            draw()

            frameCount++
            if (System.currentTimeMillis() - fpsTimer >= 1000) {
                fps = frameCount
                frameCount = 0
                fpsTimer = System.currentTimeMillis()
            }
        }
    }

    private fun update(dt: Float) {
        val boostActive = isBoosting && energy > 0f && !isGameOver
        val timeScale = if (boostActive) 0.55f else 1f
        speedMultiplier = 1f + (score / 150f).coerceAtMost(2.5f)

        if (boostActive) {
            energy = (energy - 35f * dt).coerceAtLeast(0f)
        } else if (!isGameOver) {
            energy = (energy + 12f * dt).coerceAtMost(100f)
        }

        // Update starfield dengan efek parallax gyroscope
        for (s in stars) {
            s.y += (260f * s.z * speedMultiplier * timeScale) * dt
            s.x -= tiltX * s.z * 22f * dt
            if (s.y > screenH) {
                s.y = -10f
                s.x = Random.nextFloat() * screenW
            }
            if (s.x < 0) s.x = screenW
            if (s.x > screenW) s.x = 0f
        }

        // Update partikel
        val pIter = particles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.alpha -= (450f * dt).toInt()
            if (p.alpha <= 0) pIter.remove()
        }

        if (isGameOver) return

        // Gerak pemain dari Accelerometer (responsif & halus)
        val moveSpeed = 165f
        playerX -= (tiltX * moveSpeed) * dt * 2.5f
        playerY += (tiltY * moveSpeed * 0.6f) * dt * 2.0f
        playerX = playerX.coerceIn(playerRadius + 24f, screenW - playerRadius - 24f)
        playerY = playerY.coerceIn(screenH * 0.35f, screenH - playerRadius - 80f)

        // Jejak partikel booster
        if (boostActive || Random.nextFloat() < 0.45f) {
            particles.add(
                Particle(
                    playerX + Random.nextFloat() * 20f - 10f,
                    playerY + playerRadius,
                    Random.nextFloat() * 60f - 30f,
                    Random.nextFloat() * 220f + 160f,
                    220,
                    if (boostActive) Color.CYAN else Color.MAGENTA
                )
            )
        }

        // Spawn rintangan (merah) & energy orb (hijau neon)
        spawnTimer -= dt * speedMultiplier * timeScale
        if (spawnTimer <= 0f) {
            val isOrb = Random.nextFloat() < 0.25f
            val r = if (isOrb) 26f else Random.nextFloat() * 26f + 26f
            entities.add(
                Entity(
                    x = Random.nextFloat() * (screenW - r * 2) + r,
                    y = -r * 2,
                    radius = r,
                    speed = (if (isOrb) 420f else 520f + Random.nextFloat() * 240f) * speedMultiplier,
                    isOrb = isOrb
                )
            )
            spawnTimer = if (isOrb) 0.35f else 0.48f
        }

        // Update entitas & deteksi tabrakan
        val eIter = entities.iterator()
        while (eIter.hasNext()) {
            val e = eIter.next()
            e.y += e.speed * timeScale * dt

            val dist = hypot(e.x - playerX, e.y - playerY)
            if (dist < e.radius + playerRadius - 6f) {
                if (e.isOrb) {
                    score += 10
                    energy = (energy + 25f).coerceAtMost(100f)
                    spawnBurst(e.x, e.y, Color.GREEN, 14)
                    triggerHaptic(22, 120)
                    eIter.remove()
                } else {
                    isGameOver = true
                    if (score > highScore) highScore = score
                    spawnBurst(playerX, playerY, Color.RED, 35)
                    triggerHaptic(180, 255)
                    eIter.remove()
                }
                continue
            }

            if (e.y > screenH + e.radius * 2) {
                if (!e.isOrb) score += 1
                eIter.remove()
            }
        }
    }

    private fun spawnBurst(x: Float, y: Float, color: Int, count: Int) {
        repeat(count) {
            particles.add(
                Particle(
                    x, y,
                    Random.nextFloat() * 600f - 300f,
                    Random.nextFloat() * 600f - 300f,
                    255,
                    color
                )
            )
        }
    }

    private fun draw() {
        val canvas: Canvas = surfaceHolder.lockCanvas() ?: return
        try {
            // True Black untuk layar AMOLED S20 FE
            canvas.drawColor(Color.BLACK)

            // Gambar bintang parallax
            for (s in stars) {
                paint.color = Color.argb((s.z * 85).toInt().coerceIn(40, 255), 180, 220, 255)
                canvas.drawCircle(s.x, s.y, s.z * 1.6f, paint)
            }

            // Gambar partikel
            for (p in particles) {
                paint.color = Color.argb(p.alpha.coerceIn(0, 255), Color.red(p.color), Color.green(p.color), Color.blue(p.color))
                canvas.drawCircle(p.x, p.y, 7f, paint)
            }

            // Gambar entitas
            for (e in entities) {
                if (e.isOrb) {
                    paint.color = Color.rgb(0, 255, 160)
                    canvas.drawCircle(e.x, e.y, e.radius, paint)
                    paint.color = Color.WHITE
                    canvas.drawCircle(e.x, e.y, e.radius * 0.45f, paint)
                } else {
                    paint.color = Color.rgb(255, 45, 85)
                    canvas.drawRect(e.x - e.radius, e.y - e.radius, e.x + e.radius, e.y + e.radius, paint)
                    paint.color = Color.argb(120, 255, 255, 255)
                    canvas.drawRect(e.x - e.radius * 0.5f, e.y - e.radius * 0.5f, e.x + e.radius * 0.5f, e.y + e.radius * 0.5f, paint)
                }
            }

            // Gambar pesawat pemain
            if (!isGameOver) {
                val boostActive = isBoosting && energy > 0f
                val path = Path().apply {
                    moveTo(playerX, playerY - playerRadius * 1.3f)
                    lineTo(playerX - playerRadius, playerY + playerRadius)
                    lineTo(playerX, playerY + playerRadius * 0.5f)
                    lineTo(playerX + playerRadius, playerY + playerRadius)
                    close()
                }
                paint.color = if (boostActive) Color.CYAN else Color.rgb(0, 190, 255)
                canvas.save()
                canvas.rotate((-tiltX * 3.5f).coerceIn(-25f, 25f), playerX, playerY)
                canvas.drawPath(path, paint)
                canvas.restore()
            }

            // HUD: Score & FPS
            paint.color = Color.WHITE
            paint.textSize = 54f
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("SCORE: $score", 48f, 110f, paint)

            paint.color = Color.rgb(0, 255, 160)
            paint.textSize = 36f
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("$fps FPS", screenW - 48f, 100f, paint)

            // Energy Bar (Bullet Time)
            val barW = screenW - 96f
            paint.color = Color.DKGRAY
            canvas.drawRect(48f, 140f, 48f + barW, 158f, paint)
            paint.color = if (isBoosting) Color.CYAN else Color.rgb(0, 190, 255)
            canvas.drawRect(48f, 140f, 48f + barW * (energy / 100f), 158f, paint)

            if (isGameOver) {
                paint.color = Color.argb(180, 0, 0, 0)
                canvas.drawRect(0f, 0f, screenW, screenH, paint)

                paint.textAlign = Paint.Align.CENTER
                paint.color = Color.rgb(255, 45, 85)
                paint.textSize = 96f
                canvas.drawText("GAME OVER", screenW / 2f, screenH / 2f - 60f, paint)

                paint.color = Color.WHITE
                paint.textSize = 48f
                canvas.drawText("Score: $score  |  Best: $highScore", screenW / 2f, screenH / 2f + 20f, paint)

                paint.color = Color.CYAN
                paint.textSize = 42f
                canvas.drawText("TAP TO RESTART", screenW / 2f, screenH / 2f + 120f, paint)
            }

        } finally {
            surfaceHolder.unlockCanvasAndPost(canvas)
        }
    }

    private fun triggerHaptic(durationMs: Long, amplitude: Int) {
        if (vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude.coerceIn(1, 255)))
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (isGameOver) {
                    resetGame()
                } else {
                    isBoosting = true
                    triggerHaptic(15, 70)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isBoosting = false
            }
        }
        return true
    }

    private fun resetGame() {
        entities.clear()
        particles.clear()
        score = 0
        energy = 100f
        isGameOver = false
        playerX = screenW / 2f
        playerY = screenH * 0.8f
        triggerHaptic(30, 120)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                // Low-pass filter agar pergerakan pesawat tidak bergetar
                val alpha = 0.22f
                tiltX += alpha * (event.values[0] - tiltX)
                tiltY += alpha * ((event.values[1] - 4.5f) - tiltY)
            }
            Sensor.TYPE_GYROSCOPE -> {
                gyroZ = event.values[2]
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    fun resume() {
        isPlaying = true
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gyroscope?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        thread = Thread(this)
        thread?.start()
    }

    fun pause() {
        isPlaying = false
        sensorManager.unregisterListener(this)
        try {
            thread?.join()
        } catch (_: InterruptedException) {}
    }
}
