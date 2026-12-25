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
import android.view.ScaleGestureDetector
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random

class GameView(context: Context) : SurfaceView(context), Runnable, SensorEventListener {

    private var thread: Thread? = null
    @Volatile private var isPlaying = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val surfaceHolder: SurfaceHolder = holder

    // Sensor, Audio & Haptics
    private val soundEngine = SoundEngine()
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
        vm.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    // Parallax dari sensor
    private var tiltX = 0f
    private var tiltY = 0f

    // Grid Kota 14x14
    private val gridSize = 14
    private val tiles = Array(gridSize) { x -> Array(gridSize) { y -> GridTile(x, y) } }

    // Entitas hidup
    private val cars = mutableListOf<Car>()
    private val npcs = mutableListOf<Npc>()
    private var spawnTrafficTimer = 0f

    // Ukuran dasar tile isometrik
    private val baseTileW = 128f
    private val baseTileH = 64f

    // Kamera & Gesture
    private var camX = 0f
    private var camY = 260f
    private var zoom = 1.0f
    private var screenW = 1080f
    private var screenH = 2400f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var isDragging = false

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(0.55f, 2.2f)
            return true
        }
    })

    // Ekonomi & RTS State
    private var money = 600
    private var population = 0
    private var incomePerTick = 0
    private var incomeTimer = 0f
    private var selectedTool = ToolMode.HOUSE
    private var floatingText = ""
    private var floatingTextTimer = 0f

    // Toolbar Rects
    private val toolRects = mutableListOf<Pair<ToolMode, RectF>>()

    // FPS tracking
    private var lastFrameTime = 0L
    private var fps = 0
    private var frameCount = 0
    private var fpsTimer = 0L

    init {
        generateProceduralMap()
        recalcEconomy()
    }

    private fun generateProceduralMap() {
        // Buat 2 kolam/danau acak di tengah map
        val lakeCount = 2
        repeat(lakeCount) {
            val cx = Random.nextInt(3, gridSize - 3)
            val cy = Random.nextInt(3, gridSize - 3)
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val nx = cx + dx
                    val ny = cy + dy
                    if (nx in 0 until gridSize && ny in 0 until gridSize) {
                        if (dx == 0 || dy == 0 || Random.nextFloat() < 0.4f) {
                            tiles[nx][ny].type = TileType.POND
                        }
                    }
                }
            }
        }
        // Buat jalan awal di tengah
        val mid = gridSize / 2
        for (i in 2 until gridSize - 2) {
            if (tiles[i][mid].type == TileType.EMPTY) {
                tiles[i][mid].type = TileType.ROAD
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        screenW = w.toFloat()
        screenH = h.toFloat()
        camX = screenW / 2f
        camY = screenH * 0.24f
        buildToolbarLayout()
    }

    private fun buildToolbarLayout() {
        toolRects.clear()
        val tools = ToolMode.values()
        val pad = 16f
        val barTop = screenH - 185f
        val barBottom = screenH - 45f
        val totalW = screenW - pad * 2
        val btnW = (totalW - pad * (tools.size - 1)) / tools.size

        for (i in tools.indices) {
            val left = pad + i * (btnW + pad)
            toolRects.add(tools[i] to RectF(left, barTop, left + btnW, barBottom))
        }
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
        // Animasi tumbuh bangunan
        for (x in 0 until gridSize) {
            for (y in 0 until gridSize) {
                val t = tiles[x][y]
                if (t.buildAnim < 1f) {
                    t.buildAnim = (t.buildAnim + dt * 5f).coerceAtMost(1f)
                }
            }
        }

        // Siklus pendapatan kota tiap 3 detik
        incomeTimer += dt
        if (incomeTimer >= 3f) {
            incomeTimer = 0f
            if (incomePerTick > 0) {
                money += incomePerTick
                showToast("+$incomePerTick 💰")
            }
        }

        // Spawn & update mobil di jalanan serta NPC
        spawnTrafficTimer += dt
        if (spawnTrafficTimer >= 1.5f) {
            spawnTrafficTimer = 0f
            trySpawnEntities()
        }
        updateCars(dt)
        updateNpcs(dt)

        if (floatingTextTimer > 0f) {
            floatingTextTimer = (floatingTextTimer - dt).coerceAtLeast(0f)
        }
    }

    private fun getRoadTiles(): List<GridTile> {
        val list = mutableListOf<GridTile>()
        for (x in 0 until gridSize) {
            for (y in 0 until gridSize) {
                if (tiles[x][y].type == TileType.ROAD) list.add(tiles[x][y])
            }
        }
        return list
    }

    private fun getWalkableTiles(): List<GridTile> {
        val list = mutableListOf<GridTile>()
        for (x in 0 until gridSize) {
            for (y in 0 until gridSize) {
                val t = tiles[x][y].type
                if (t == TileType.ROAD || t == TileType.HOUSE || t == TileType.SHOP || t == TileType.PARK) {
                    list.add(tiles[x][y])
                }
            }
        }
        return list
    }

    private fun trySpawnEntities() {
        val roads = getRoadTiles()
        if (roads.isNotEmpty() && cars.size < (roads.size / 2).coerceIn(2, 14)) {
            val start = roads.random()
            val carColors = intArrayOf(
                Color.rgb(255, 80, 90),
                Color.rgb(80, 210, 255),
                Color.rgb(255, 215, 70),
                Color.rgb(240, 240, 245)
            )
            cars.add(
                Car(
                    gx = start.x.toFloat(),
                    gy = start.y.toFloat(),
                    targetX = start.x,
                    targetY = start.y,
                    speed = 1.4f + Random.nextFloat() * 0.9f,
                    color = carColors.random()
                )
            )
        }

        val walkables = getWalkableTiles()
        if (walkables.isNotEmpty() && npcs.size < (population / 3).coerceIn(4, 24)) {
            val start = walkables.random()
            val npcColors = intArrayOf(
                Color.rgb(255, 190, 120),
                Color.rgb(120, 255, 180),
                Color.rgb(255, 140, 210),
                Color.rgb(220, 220, 255)
            )
            npcs.add(
                Npc(
                    gx = start.x + Random.nextFloat() * 0.6f - 0.3f,
                    gy = start.y + Random.nextFloat() * 0.6f - 0.3f,
                    targetX = start.x.toFloat(),
                    targetY = start.y.toFloat(),
                    speed = 0.45f + Random.nextFloat() * 0.3f,
                    color = npcColors.random()
                )
            )
        }
    }

    private fun updateCars(dt: Float) {
        val dirs = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        val iter = cars.iterator()
        while (iter.hasNext()) {
            val c = iter.next()
            val dx = c.targetX - c.gx
            val dy = c.targetY - c.gy
            val dist = hypot(dx, dy)

            if (dist < 0.06f) {
                c.gx = c.targetX.toFloat()
                c.gy = c.targetY.toFloat()
                if (tiles[c.targetX][c.targetY].type != TileType.ROAD) {
                    iter.remove()
                    continue
                }
                val neighbors = dirs.map { (ox, oy) -> (c.targetX + ox) to (c.targetY + oy) }
                    .filter { (nx, ny) -> nx in 0 until gridSize && ny in 0 until gridSize && tiles[nx][ny].type == TileType.ROAD }
                if (neighbors.isEmpty()) {
                    iter.remove()
                    continue
                }
                val next = neighbors.random()
                c.targetX = next.first
                c.targetY = next.second
            } else {
                val step = (c.speed * dt).coerceAtMost(dist)
                c.gx += (dx / dist) * step
                c.gy += (dy / dist) * step
            }
        }
    }

    private fun updateNpcs(dt: Float) {
        val iter = npcs.iterator()
        while (iter.hasNext()) {
            val n = iter.next()
            val dx = n.targetX - n.gx
            val dy = n.targetY - n.gy
            val dist = hypot(dx, dy)

            if (dist < 0.05f) {
                val walkables = getWalkableTiles()
                if (walkables.isEmpty()) {
                    iter.remove()
                    continue
                }
                val next = walkables.random()
                n.targetX = next.x + Random.nextFloat() * 0.6f - 0.3f
                n.targetY = next.y + Random.nextFloat() * 0.6f - 0.3f
            } else {
                val step = (n.speed * dt).coerceAtMost(dist)
                n.gx += (dx / dist) * step
                n.gy += (dy / dist) * step
            }
        }
    }

    private fun recalcEconomy() {
        var pop = 0
        var inc = 0
        for (x in 0 until gridSize) {
            for (y in 0 until gridSize) {
                val type = tiles[x][y].type
                pop += type.popDelta
                inc += type.incomePerTick
            }
        }
        population = pop.coerceAtLeast(0)
        incomePerTick = inc
    }

    private fun showToast(msg: String) {
        floatingText = msg
        floatingTextTimer = 1.6f
    }

    private fun gridToScreen(gx: Int, gy: Int): PointF {
        return gridToScreenFloat(gx.toFloat(), gy.toFloat())
    }

    private fun gridToScreenFloat(gx: Float, gy: Float): PointF {
        val tw = baseTileW * zoom
        val th = baseTileH * zoom
        val parallaxX = -tiltX * 14f
        val parallaxY = -tiltY * 10f
        val sx = camX + parallaxX + (gx - gy) * (tw / 2f)
        val sy = camY + parallaxY + (gx + gy) * (th / 2f)
        return PointF(sx, sy)
    }

    private fun screenToGrid(sx: Float, sy: Float): Pair<Int, Int>? {
        val tw = baseTileW * zoom
        val th = baseTileH * zoom
        val parallaxX = -tiltX * 14f
        val parallaxY = -tiltY * 10f
        val dx = sx - (camX + parallaxX)
        val dy = sy - (camY + parallaxY)
        val gx = ((dx / (tw / 2f) + dy / (th / 2f)) / 2f).roundToInt()
        val gy = ((dy / (th / 2f) - dx / (tw / 2f)) / 2f).roundToInt()
        return if (gx in 0 until gridSize && gy in 0 until gridSize) gx to gy else null
    }

    private fun draw() {
        val canvas: Canvas = surfaceHolder.lockCanvas() ?: return
        try {
            // True Black untuk layar AMOLED S20 FE
            canvas.drawColor(Color.BLACK)

            val tw = baseTileW * zoom
            val th = baseTileH * zoom
            val path = Path()

            // Render isometrik dari belakang ke depan (painter's algorithm)
            for (x in 0 until gridSize) {
                for (y in 0 until gridSize) {
                    val tile = tiles[x][y]
                    val p = gridToScreen(x, y)
                    val cx = p.x
                    val cy = p.y
                    val type = tile.type
                    val h = type.height * zoom * tile.buildAnim

                    // Alas tile (diamond)
                    path.reset()
                    path.moveTo(cx, cy - th / 2f)
                    path.lineTo(cx + tw / 2f, cy)
                    path.lineTo(cx, cy + th / 2f)
                    path.lineTo(cx - tw / 2f, cy)
                    path.close()

                    paint.style = Paint.Style.FILL
                    paint.color = if (type == TileType.POND) type.topColor else TileType.EMPTY.topColor
                    canvas.drawPath(path, paint)

                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1.5f
                    paint.color = Color.argb(65, 255, 255, 255)
                    canvas.drawPath(path, paint)

                    // Jika ada bangunan / jalan / taman, gambar balok isometrik 3D
                    if (h > 0.5f) {
                        paint.style = Paint.Style.FILL

                        // Sisi kiri
                        path.reset()
                        path.moveTo(cx - tw / 2f, cy)
                        path.lineTo(cx, cy + th / 2f)
                        path.lineTo(cx, cy + th / 2f - h)
                        path.lineTo(cx - tw / 2f, cy - h)
                        path.close()
                        paint.color = type.leftColor
                        canvas.drawPath(path, paint)

                        // Sisi kanan
                        path.reset()
                        path.moveTo(cx, cy + th / 2f)
                        path.lineTo(cx + tw / 2f, cy)
                        path.lineTo(cx + tw / 2f, cy - h)
                        path.lineTo(cx, cy + th / 2f - h)
                        path.close()
                        paint.color = type.rightColor
                        canvas.drawPath(path, paint)

                        // Atap
                        path.reset()
                        path.moveTo(cx, cy - th / 2f - h)
                        path.lineTo(cx + tw / 2f, cy - h)
                        path.lineTo(cx, cy + th / 2f - h)
                        path.lineTo(cx - tw / 2f, cy - h)
                        path.close()
                        paint.color = type.topColor
                        canvas.drawPath(path, paint)
                    }
                }
            }

            // Render Mobil
            paint.style = Paint.Style.FILL
            for (c in cars) {
                val pos = gridToScreenFloat(c.gx, c.gy)
                val w = 18f * zoom
                val h = 10f * zoom
                paint.color = c.color
                canvas.drawRoundRect(
                    pos.x - w / 2f,
                    pos.y - h - 4f * zoom,
                    pos.x + w / 2f,
                    pos.y - 2f * zoom,
                    4f * zoom,
                    4f * zoom,
                    paint
                )
                paint.color = Color.argb(180, 255, 255, 200)
                canvas.drawCircle(pos.x + w * 0.3f, pos.y - h * 0.7f, 2.5f * zoom, paint)
            }

            // Render NPC / Warga
            for (n in npcs) {
                val pos = gridToScreenFloat(n.gx, n.gy)
                paint.color = n.color
                canvas.drawCircle(pos.x, pos.y - 6f * zoom, 4.5f * zoom, paint)
            }

            // HUD Atas
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(190, 12, 16, 22)
            canvas.drawRect(0f, 0f, screenW, 130f, paint)

            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textAlign = Paint.Align.LEFT
            paint.textSize = 42f
            paint.color = Color.rgb(255, 215, 65)
            canvas.drawText("$$money (+$incomePerTick)", 36f, 82f, paint)

            paint.textAlign = Paint.Align.CENTER
            paint.color = Color.rgb(100, 220, 255)
            canvas.drawText("Pop: $population", screenW / 2f + 60f, 82f, paint)

            paint.textAlign = Paint.Align.RIGHT
            paint.textSize = 32f
            paint.color = Color.rgb(0, 255, 160)
            canvas.drawText("$fps FPS", screenW - 32f, 80f, paint)

            // Notifikasi melayang
            if (floatingTextTimer > 0f) {
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = 40f
                paint.color = Color.argb((floatingTextTimer.coerceAtMost(1f) * 255).toInt(), 255, 255, 255)
                canvas.drawText(floatingText, screenW / 2f, 195f, paint)
            }

            // Toolbar Bawah
            for ((mode, rect) in toolRects) {
                val isSelected = (mode == selectedTool)
                paint.style = Paint.Style.FILL
                paint.color = if (isSelected) Color.rgb(0, 170, 255) else Color.argb(215, 24, 30, 40)
                canvas.drawRoundRect(rect, 18f, 18f, paint)

                paint.style = Paint.Style.STROKE
                paint.strokeWidth = if (isSelected) 4f else 2f
                paint.color = if (mode == ToolMode.BULLDOZE) Color.rgb(255, 70, 90) else Color.rgb(100, 220, 255)
                canvas.drawRoundRect(rect, 18f, 18f, paint)

                paint.style = Paint.Style.FILL
                paint.textAlign = Paint.Align.CENTER
                paint.color = Color.WHITE
                paint.textSize = 26f
                canvas.drawText(mode.label, rect.centerX(), rect.centerY() - 6f, paint)

                val subText = if (mode.tileType != null) "$${mode.tileType.cost}" else "Free"
                paint.textSize = 22f
                paint.color = if (isSelected) Color.YELLOW else Color.LTGRAY
                canvas.drawText(subText, rect.centerX(), rect.centerY() + 28f, paint)
            }

        } finally {
            surfaceHolder.unlockCanvasAndPost(canvas)
        }
    }

    private fun handleTileTap(gx: Int, gy: Int) {
        val tile = tiles[gx][gy]

        if (selectedTool == ToolMode.BULLDOZE) {
            // Sesuai aturan klasik: petak kosong & kolam/danau tidak bisa dihancurkan
            if (tile.type == TileType.EMPTY || tile.type == TileType.POND) {
                showToast("Tidak bisa dihancurkan!")
                triggerHaptic(20, 90)
                return
            }
            tile.type = TileType.EMPTY
            tile.buildAnim = 1f
            recalcEconomy()
            triggerHaptic(35, 180)
            soundEngine.playExplosion()
            showToast("Dihancurkan")
            return
        }

        val target = selectedTool.tileType ?: return
        if (tile.type == TileType.POND) {
            showToast("Tidak bisa bangun di danau!")
            triggerHaptic(20, 80)
            return
        }
        if (tile.type == target) return

        if (money < target.cost) {
            showToast("Uang tidak cukup!")
            triggerHaptic(20, 80)
            return
        }

        money -= target.cost
        tile.type = target
        tile.buildAnim = 0.05f
        recalcEconomy()
        triggerHaptic(22, 140)
        soundEngine.playOrbPickup()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.x
                touchDownY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                isDragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    if (hypot(event.x - touchDownX, event.y - touchDownY) > 18f) {
                        isDragging = true
                    }
                    if (isDragging) {
                        camX += dx
                        camY += dy
                    }
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging && event.pointerCount == 1) {
                    // Cek apakah user mengetuk toolbar bawah
                    for ((mode, rect) in toolRects) {
                        if (rect.contains(event.x, event.y)) {
                            selectedTool = mode
                            triggerHaptic(15, 90)
                            soundEngine.playClick()
                            return true
                        }
                    }

                    // Jika di area map, bangun / hancurkan tile
                    val gridPos = screenToGrid(event.x, event.y)
                    if (gridPos != null) {
                        handleTileTap(gridPos.first, gridPos.second)
                    }
                }
            }
        }
        return true
    }

    private fun triggerHaptic(durationMs: Long, amplitude: Int) {
        if (vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude.coerceIn(1, 255)))
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val alpha = 0.15f
            tiltX += alpha * (event.values[0] - tiltX)
            tiltY += alpha * ((event.values[1] - 4.5f) - tiltY)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    fun resume() {
        isPlaying = true
        soundEngine.startBgm()
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        thread = Thread(this)
        thread?.start()
    }

    fun pause() {
        isPlaying = false
        soundEngine.stopBgm()
        sensorManager.unregisterListener(this)
        try {
            thread?.join()
        } catch (_: InterruptedException) {}
    }
}
