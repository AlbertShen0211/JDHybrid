package com.hf.cam

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.graphics.drawable.GradientDrawable
import android.widget.RelativeLayout
import android.widget.TextView
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

class MainActivity : Activity(), GLSurfaceView.Renderer, View.OnTouchListener {

    private var glSurfaceView: GLSurfaceView? = null
    private lateinit var scoreText: TextView
    private lateinit var lvl1Text: TextView
    private lateinit var lvl2Text: TextView
    private var vibrator: Vibrator? = null

    private var isReadyToRender = false
    private var time = 0.0f

    // Game Physics
    private var playerY = 0f
    private var playerVelocity = 0f
    private val gravity = 30f
    private val bounceForce = 12f

    // Tower State
    private var towerRotation = 0f
    private var towerRotationTarget = 0f
    private var towerYOffset = 0f
    private var targetTowerYOffset = 0f

    private var lastTouchX = 0f

    // Rings
    class RingDef(val index: Int, var y: Float, val gapStart: Float, val gapEnd: Float, val dangerStart: Float, val dangerEnd: Float, var isBroken: Boolean, var passed: Boolean = false)
    private val rings = mutableListOf<RingDef>()
    private val ringSpacing = 3.0f // More depth between layers
    private val maxRings = 20

    private var level = 1
    private var score = 0
    private var combo = 0
    private var isGameOver = false
    private var isLevelComplete = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        val rootLayout = RelativeLayout(this)
        rootLayout.setBackgroundColor(Color.parseColor("#FDFDFD")) // Very light background

        try {
            System.loadLibrary("nebula_engine")
            glSurfaceView = GLSurfaceView(this).apply {
                setEGLContextClientVersion(3)
                setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                setRenderer(this@MainActivity)
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                setOnTouchListener(this@MainActivity)
            }
            rootLayout.addView(glSurfaceView, RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT)
        } catch (e: Throwable) {
            Log.e("Nebula", "Failed to init GLSurfaceView or Load Library", e)
        }

        // Top Bar Layout
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            id = View.generateViewId()
        }
        val paramsTopBar = RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.WRAP_CONTENT)
        paramsTopBar.topMargin = 120
        rootLayout.addView(topBar, paramsTopBar)

        // Level 1
        lvl1Text = TextView(this).apply {
            text = "1"
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            background = createCircleDrawable(Color.parseColor("#FF9800"))
            layoutParams = LinearLayout.LayoutParams(80, 80)
        }
        topBar.addView(lvl1Text)

        // Line
        val line = View(this).apply {
            setBackgroundColor(Color.parseColor("#FF9800"))
            layoutParams = LinearLayout.LayoutParams(200, 10)
        }
        topBar.addView(line)

        // Level 2
        lvl2Text = TextView(this).apply {
            text = "2"
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            background = createCircleDrawable(Color.parseColor("#B0BEC5"))
            layoutParams = LinearLayout.LayoutParams(80, 80)
        }
        topBar.addView(lvl2Text)

        // Score Text
        scoreText = TextView(this).apply {
            text = "0"
            setTextColor(Color.parseColor("#FF9800"))
            textSize = 64f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 4f, Color.parseColor("#40000000"))
        }
        val paramsScore = RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT)
        paramsScore.addRule(RelativeLayout.BELOW, topBar.id)
        paramsScore.addRule(RelativeLayout.CENTER_HORIZONTAL)
        paramsScore.topMargin = 60
        rootLayout.addView(scoreText, paramsScore)

        vibrator = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        setContentView(rootLayout)
        initGame()
    }

    private fun createCircleDrawable(color: Int): GradientDrawable {
        val drawable = GradientDrawable()
        drawable.shape = GradientDrawable.OVAL
        drawable.setColor(color)
        return drawable
    }

    private fun initGame(keepScore: Boolean = false) {
        rings.clear()
        playerY = 2f
        playerVelocity = 0f
        towerRotation = 0f
        towerRotationTarget = 0f
        towerYOffset = 0f
        targetTowerYOffset = 0f
        if (!keepScore) {
            score = 0
            level = 1
        }
        combo = 0
        isGameOver = false
        isLevelComplete = false
        nezhaView.isFireMode = false

        val numRings = Math.min(10 + level * 2, maxRings)
        for (i in 0 until numRings) {
            generateRing(i, level)
        }

        runOnUiThread {
            scoreText.text = score.toString()
            scoreText.setTextColor(Color.parseColor("#FF9800"))
            lvl1Text.text = level.toString()
            lvl2Text.text = (level + 1).toString()
        }
    }

    private fun generateRing(index: Int, level: Int) {
        val y = -index * ringSpacing

        // First ring is safe, with a normal gap
        if (index == 0) {
            val ring = RingDef(index, y, 0f, 60f, 0f, 0f, false)
            rings.add(ring)
            if (isReadyToRender) glSurfaceView?.queueEvent { nativeInitRing(index, 0f, 60f, 0f, 0f) }
            return
        }

        val gapSize = Math.max(50f, 100f - level * 5f) // Larger gaps
        val gapStart = (Math.random() * 360).toFloat()
        val gapEnd = (gapStart + gapSize) % 360f

        val dangerSize = Math.min(180f, 40f + level * 10f)
        val dangerStart = (gapEnd + 20f + Math.random() * 100f).toFloat() % 360f
        val dangerEnd = (dangerStart + dangerSize) % 360f

        val ring = RingDef(index, y, gapStart, gapEnd, dangerStart, dangerEnd, false)
        rings.add(ring)

        if (isReadyToRender) {
            glSurfaceView?.queueEvent {
                nativeInitRing(index, gapStart, gapEnd, dangerStart, dangerEnd)
            }
        }
    }

    override fun onTouch(v: View?, event: MotionEvent?): Boolean {
        if (event == null || !isReadyToRender) return false
        if (isGameOver) {
            if (event.action == MotionEvent.ACTION_DOWN) {
                initGame()
            }
            return true
        }

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                towerRotationTarget -= dx * 0.8f
                lastTouchX = event.x
            }
        }
        return true
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        nativeSurfaceCreated()
        isReadyToRender = true
        for (ring in rings) {
            nativeInitRing(ring.index, ring.gapStart, ring.gapEnd, ring.dangerStart, ring.dangerEnd)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        nativeSurfaceChanged(width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!isReadyToRender) return
        val dt = 0.016f
        time += dt

        if (!isGameOver && !isLevelComplete) {
            // Physics
            playerVelocity -= gravity * dt
            playerY += playerVelocity * dt

            // Smooth rotation
            towerRotation += (towerRotationTarget - towerRotation) * 15f * dt

            // Collision Detection
            var hitRing: RingDef? = null
            for (ring in rings) {
                if (!ring.isBroken && playerVelocity < 0 && playerY <= ring.y + 0.4f && playerY >= ring.y - 0.4f) {
                    hitRing = ring
                    break
                }
            }

            if (hitRing != null) {
                var playerAngle = (90f - towerRotation) % 360f
                if (playerAngle < 0) playerAngle += 360f

                val inGap = isAngleBetween(playerAngle, hitRing.gapStart, hitRing.gapEnd)
                val inDanger = isAngleBetween(playerAngle, hitRing.dangerStart, hitRing.dangerEnd)

                if (inGap) {
                    // Fall through
                    if (!hitRing.passed) {
                        hitRing.passed = true
                        score++
                        combo++
                        runOnUiThread { scoreText.text = score.toString() }
                    }
                } else if (inDanger) {
                    if (combo >= 3) {
                        // Break danger platform
                        hitRing.isBroken = true
                        combo = 0
                        playerVelocity = bounceForce
                        triggerVibration(100)
                        nativeExplodeRing(hitRing.index)
                    } else {
                        // Die
                        isGameOver = true
                        triggerVibration(200)
                        runOnUiThread {
                            scoreText.text = "!"
                            scoreText.setTextColor(Color.RED)
                        }
                    }
                } else {
                    // Bounce or Break
                    if (combo >= 3) {
                        hitRing.isBroken = true
                        combo = 0
                        playerVelocity = bounceForce
                        triggerVibration(100)
                        nativeExplodeRing(hitRing.index)
                    } else {
                        playerVelocity = bounceForce
                        combo = 0
                        playerY = hitRing.y + 0.4f
                        triggerVibration(20)
                        nativeAddSplatter(hitRing.y, towerRotation)
                    }
                }
            }

            // Level Complete Check
            if (rings.isNotEmpty() && playerY < rings.last().y - 2f && !isLevelComplete) {
                isLevelComplete = true
                triggerVibration(500)
                runOnUiThread {
                    scoreText.text = "★"
                    scoreText.setTextColor(Color.GREEN)
                }
                Thread {
                    Thread.sleep(1500)
                    runOnUiThread {
                        level++
                        initGame(keepScore = true)
                    }
                }.start()
            }

            // Camera follow - only move down, never up
            val targetY = -playerY + 1.5f
            if (targetY > targetTowerYOffset) {
                targetTowerYOffset = targetY
            }
            towerYOffset += (targetTowerYOffset - towerYOffset) * 8f * dt
        }

        nativeSetPlayerY(playerY)
        nativeSetTime(time)
        nativeSetTowerState(towerRotation, towerYOffset)
        nativeDrawFrame()
    }

    private fun isAngleBetween(angle: Float, start: Float, end: Float): Boolean {
        if (start == end) return false
        if (start < end) {
            return angle in start..end
        } else {
            return angle >= start || angle <= end
        }
    }

    private fun triggerVibration(duration: Long) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            vibrator?.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(duration)
        }
    }

    override fun onResume() {
        super.onResume()
        glSurfaceView?.onResume()
    }

    override fun onPause() {
        super.onPause()
        glSurfaceView?.onPause()
    }

    private external fun nativeSetPlayerY(y: Float)
    private external fun nativeAddSplatter(y: Float, rotation: Float)
    private external fun nativeSurfaceCreated()
    private external fun nativeSurfaceChanged(width: Int, height: Int)
    private external fun nativeSurfaceDestroyed()
    private external fun nativeSetTime(time: Float)
    private external fun nativeSetTowerState(rotation: Float, yOffset: Float)
    private external fun nativeInitRing(index: Int, gapStart: Float, gapEnd: Float, dangerStart: Float, dangerEnd: Float)
    private external fun nativeExplodeRing(index: Int)
    private external fun nativeDrawFrame()
}
