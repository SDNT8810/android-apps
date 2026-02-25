package com.sdnt.sensordashboard

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.components.Legend
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private lateinit var locationManager: LocationManager

    private lateinit var textLat: android.widget.TextView
    private lateinit var textLon: android.widget.TextView
    private lateinit var textPressure: android.widget.TextView
    private lateinit var textBaroAltitude: android.widget.TextView

    private data class Plot3(
        val chart: LineChart,
        val xSet: LineDataSet,
        val ySet: LineDataSet,
        val zSet: LineDataSet
    )

    private lateinit var rpyPlot: Plot3
    private lateinit var accelPlot: Plot3
    private lateinit var gyroPlot: Plot3
    private lateinit var magPlot: Plot3

    private val rotMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private var startTimestampNs: Long = -1L

    private val locationPermissions = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.any { it }) {
            startLocationUpdates()
        } else {
            textLat.text = getString(R.string.permission_missing)
            textLon.text = getString(R.string.permission_missing)
        }
    }

    private val locationListener = LocationListener { location: Location ->
        textLat.text = getString(R.string.lat_fmt, location.latitude)
        textLon.text = getString(R.string.lon_fmt, location.longitude)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        textLat = findViewById(R.id.textLat)
        textLon = findViewById(R.id.textLon)
        textPressure = findViewById(R.id.textPressure)
        textBaroAltitude = findViewById(R.id.textBaroAltitude)

        rpyPlot = createPlot(findViewById(R.id.chartRpy), "Roll", "Pitch", "Yaw")
        accelPlot = createPlot(findViewById(R.id.chartAccel), "Ax", "Ay", "Az")
        gyroPlot = createPlot(findViewById(R.id.chartGyro), "Gx", "Gy", "Gz")
        magPlot = createPlot(findViewById(R.id.chartMag), "Mx", "My", "Mz")

        ensureLocationAccess()
    }

    override fun onResume() {
        super.onResume()
        register(Sensor.TYPE_ROTATION_VECTOR)
        register(Sensor.TYPE_ACCELEROMETER)
        register(Sensor.TYPE_GYROSCOPE)
        register(Sensor.TYPE_MAGNETIC_FIELD)
        register(Sensor.TYPE_PRESSURE)
        startLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
        locationManager.removeUpdates(locationListener)
    }

    private fun register(sensorType: Int) {
        sensorManager.getDefaultSensor(sensorType)?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    private fun createPlot(chart: LineChart, xName: String, yName: String, zName: String): Plot3 {
        val xSet = makeSet(xName, 0xFFE53935.toInt())
        val ySet = makeSet(yName, 0xFF43A047.toInt())
        val zSet = makeSet(zName, 0xFF1E88E5.toInt())

        chart.data = LineData(xSet, ySet, zSet)
        chart.description.isEnabled = false
        chart.setTouchEnabled(true)
        chart.setPinchZoom(true)

        chart.axisRight.isEnabled = false
        chart.xAxis.position = XAxis.XAxisPosition.BOTTOM
        chart.xAxis.setDrawGridLines(false)
        chart.axisLeft.setDrawGridLines(true)

        chart.legend.form = Legend.LegendForm.LINE
        chart.legend.isWordWrapEnabled = true

        return Plot3(chart, xSet, ySet, zSet)
    }

    private fun makeSet(label: String, color: Int): LineDataSet {
        return LineDataSet(mutableListOf(), label).apply {
            this.color = color
            lineWidth = 1.8f
            setDrawCircles(false)
            setDrawValues(false)
            mode = LineDataSet.Mode.LINEAR
        }
    }

    private fun elapsedSeconds(tsNs: Long): Float {
        if (startTimestampNs < 0L) startTimestampNs = tsNs
        return (tsNs - startTimestampNs) / 1_000_000_000f
    }

    private fun append(plot: Plot3, t: Float, x: Float, y: Float, z: Float) {
        plot.xSet.addEntry(Entry(t, x))
        plot.ySet.addEntry(Entry(t, y))
        plot.zSet.addEntry(Entry(t, z))

        plot.chart.data.notifyDataChanged()
        plot.chart.notifyDataSetChanged()
        plot.chart.setVisibleXRangeMaximum(30f)
        plot.chart.moveViewToX(t)
        plot.chart.invalidate()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val t = elapsedSeconds(event.timestamp)
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                SensorManager.getOrientation(rotMatrix, orientation)

                val yaw = Math.toDegrees(orientation[0].toDouble()).toFloat()
                val pitch = Math.toDegrees(orientation[1].toDouble()).toFloat()
                val roll = Math.toDegrees(orientation[2].toDouble()).toFloat()

                append(rpyPlot, t, roll, pitch, yaw)
            }

            Sensor.TYPE_ACCELEROMETER -> {
                append(accelPlot, t, event.values[0], event.values[1], event.values[2])
            }

            Sensor.TYPE_GYROSCOPE -> {
                append(gyroPlot, t, event.values[0], event.values[1], event.values[2])
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                append(magPlot, t, event.values[0], event.values[1], event.values[2])
            }

            Sensor.TYPE_PRESSURE -> {
                val pressure = event.values[0]
                val altitude = SensorManager.getAltitude(
                    SensorManager.PRESSURE_STANDARD_ATMOSPHERE,
                    pressure
                )
                textPressure.text = getString(R.string.pressure_fmt, pressure)
                textBaroAltitude.text = getString(R.string.baro_alt_fmt, altitude)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Minimal app: no-op
    }

    private fun ensureLocationAccess() {
        val granted = locationPermissions.all {
            ActivityCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) startLocationUpdates() else permissionLauncher.launch(locationPermissions)
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val hasFine = ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) return

        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        providers.forEach { provider ->
            if (locationManager.isProviderEnabled(provider)) {
                locationManager.requestLocationUpdates(provider, 1000L, 0f, locationListener)
                locationManager.getLastKnownLocation(provider)?.let { location ->
                    textLat.text = getString(R.string.lat_fmt, location.latitude)
                    textLon.text = getString(R.string.lon_fmt, location.longitude)
                }
            }
        }
    }
}
