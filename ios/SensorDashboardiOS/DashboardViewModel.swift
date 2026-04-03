import Combine
import CoreLocation
import CoreMotion
import Foundation

struct TripleAxisSample {
    let time: Double
    let x: Double
    let y: Double
    let z: Double
}

final class DashboardViewModel: NSObject, ObservableObject, CLLocationManagerDelegate {
    static let chartWindow: Double = 30
    private static let maxSamples = 300
    private static let standardGravity = 9.80665
    private static let standardSeaLevelPressureHpa = 1013.25

    @Published private(set) var attitudeSamples: [TripleAxisSample] = []
    @Published private(set) var accelerometerSamples: [TripleAxisSample] = []
    @Published private(set) var gyroscopeSamples: [TripleAxisSample] = []
    @Published private(set) var magnetometerSamples: [TripleAxisSample] = []

    @Published private(set) var latitudeText = "--"
    @Published private(set) var longitudeText = "--"
    @Published private(set) var pressureText = "-- hPa"
    @Published private(set) var altitudeText = "-- m"

    @Published private(set) var locationStatus: String? = "Requesting location permission"
    @Published private(set) var altimeterStatus: String? = nil
    @Published private(set) var attitudeStatus: String? = "Waiting for motion data"
    @Published private(set) var accelerometerStatus: String? = "Waiting for accelerometer data"
    @Published private(set) var gyroscopeStatus: String? = "Waiting for gyroscope data"
    @Published private(set) var magnetometerStatus: String? = "Waiting for magnetometer data"
    @Published private(set) var showLocationSettingsButton = false

    private let motionManager = CMMotionManager()
    private let altimeter = CMAltimeter()
    private let locationManager = CLLocationManager()

    private var startDate = Date()
    private var isRunning = false

    override init() {
        super.init()
        locationManager.delegate = self
        locationManager.desiredAccuracy = kCLLocationAccuracyBest
    }

    func start() {
        guard !isRunning else { return }
        isRunning = true
        resetChartData()
        startDate = Date()
        startLocation()
        startAttitude()
        startAccelerometer()
        startGyroscope()
        startMagnetometer()
        startAltimeter()
    }

    func stop() {
        guard isRunning else { return }
        isRunning = false
        motionManager.stopDeviceMotionUpdates()
        motionManager.stopAccelerometerUpdates()
        motionManager.stopGyroUpdates()
        motionManager.stopMagnetometerUpdates()
        altimeter.stopRelativeAltitudeUpdates()
        locationManager.stopUpdatingLocation()
    }

    func requestLocationPermission() {
        locationManager.requestWhenInUseAuthorization()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .authorizedAlways, .authorizedWhenInUse:
            locationStatus = nil
            showLocationSettingsButton = false
            locationManager.startUpdatingLocation()
        case .notDetermined:
            locationStatus = "Location permission is required to show latitude and longitude."
            showLocationSettingsButton = false
        case .restricted:
            locationStatus = "Location access is restricted on this device."
            showLocationSettingsButton = false
        case .denied:
            locationStatus = "Location permission was denied."
            showLocationSettingsButton = true
        @unknown default:
            locationStatus = "Location authorization state is unknown."
            showLocationSettingsButton = true
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let location = locations.last else { return }
        latitudeText = String(format: "%.6f", location.coordinate.latitude)
        longitudeText = String(format: "%.6f", location.coordinate.longitude)
        locationStatus = nil
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        locationStatus = "Location updates failed: \(error.localizedDescription)"
    }

    private func startLocation() {
        switch locationManager.authorizationStatus {
        case .authorizedAlways, .authorizedWhenInUse:
            locationStatus = nil
            showLocationSettingsButton = false
            locationManager.startUpdatingLocation()
        case .notDetermined:
            requestLocationPermission()
        case .restricted:
            locationStatus = "Location access is restricted on this device."
        case .denied:
            locationStatus = "Location permission was denied."
            showLocationSettingsButton = true
        @unknown default:
            locationStatus = "Location authorization state is unknown."
            showLocationSettingsButton = true
        }
    }

    private func startAttitude() {
        guard motionManager.isDeviceMotionAvailable else {
            attitudeStatus = "Attitude data unavailable on this device"
            return
        }

        let availableFrames = CMMotionManager.availableAttitudeReferenceFrames()
        let referenceFrame: CMAttitudeReferenceFrame
        if availableFrames.contains(.xMagneticNorthZVertical) {
            referenceFrame = .xMagneticNorthZVertical
            attitudeStatus = nil
        } else {
            referenceFrame = .xArbitraryZVertical
            attitudeStatus = "Yaw uses an arbitrary reference frame on this device"
        }

        motionManager.deviceMotionUpdateInterval = 0.1
        motionManager.startDeviceMotionUpdates(using: referenceFrame, to: .main) { [weak self] motion, error in
            guard let self else { return }
            if let error {
                self.attitudeStatus = "Attitude updates failed: \(error.localizedDescription)"
                return
            }
            guard let motion else { return }

            let roll = motion.attitude.roll * 180 / .pi
            let pitch = motion.attitude.pitch * 180 / .pi
            let yaw = motion.attitude.yaw * 180 / .pi
            self.attitudeSamples = self.appendingSample((roll, pitch, yaw), to: self.attitudeSamples)
            if self.attitudeStatus == "Waiting for motion data" {
                self.attitudeStatus = nil
            }
        }
    }

    private func startAccelerometer() {
        guard motionManager.isAccelerometerAvailable else {
            accelerometerStatus = "Accelerometer unavailable on this device"
            return
        }

        motionManager.accelerometerUpdateInterval = 0.1
        motionManager.startAccelerometerUpdates(to: .main) { [weak self] data, error in
            guard let self else { return }
            if let error {
                self.accelerometerStatus = "Accelerometer updates failed: \(error.localizedDescription)"
                return
            }
            guard let data else { return }

            let scale = Self.standardGravity
            self.accelerometerSamples = self.appendingSample(
                (
                    data.acceleration.x * scale,
                    data.acceleration.y * scale,
                    data.acceleration.z * scale
                ),
                to: self.accelerometerSamples
            )
            self.accelerometerStatus = nil
        }
    }

    private func startGyroscope() {
        guard motionManager.isGyroAvailable else {
            gyroscopeStatus = "Gyroscope unavailable on this device"
            return
        }

        motionManager.gyroUpdateInterval = 0.1
        motionManager.startGyroUpdates(to: .main) { [weak self] data, error in
            guard let self else { return }
            if let error {
                self.gyroscopeStatus = "Gyroscope updates failed: \(error.localizedDescription)"
                return
            }
            guard let data else { return }

            self.gyroscopeSamples = self.appendingSample(
                (
                    data.rotationRate.x,
                    data.rotationRate.y,
                    data.rotationRate.z
                ),
                to: self.gyroscopeSamples
            )
            self.gyroscopeStatus = nil
        }
    }

    private func startMagnetometer() {
        guard motionManager.isMagnetometerAvailable else {
            magnetometerStatus = "Magnetometer unavailable on this device"
            return
        }

        motionManager.magnetometerUpdateInterval = 0.1
        motionManager.startMagnetometerUpdates(to: .main) { [weak self] data, error in
            guard let self else { return }
            if let error {
                self.magnetometerStatus = "Magnetometer updates failed: \(error.localizedDescription)"
                return
            }
            guard let data else { return }

            self.magnetometerSamples = self.appendingSample(
                (
                    data.magneticField.x,
                    data.magneticField.y,
                    data.magneticField.z
                ),
                to: self.magnetometerSamples
            )
            self.magnetometerStatus = nil
        }
    }

    private func startAltimeter() {
        guard CMAltimeter.isRelativeAltitudeAvailable() else {
            altimeterStatus = "Barometer / altimeter unavailable on this device"
            return
        }

        altimeter.startRelativeAltitudeUpdates(to: .main) { [weak self] data, error in
            guard let self else { return }
            if let error {
                self.altimeterStatus = "Altimeter updates failed: \(error.localizedDescription)"
                return
            }
            guard let data else { return }

            let pressureHpa = data.pressure.doubleValue * 10.0
            let altitude = 44330.0 * (1.0 - pow(pressureHpa / Self.standardSeaLevelPressureHpa, 0.1903))

            self.pressureText = String(format: "%.2f hPa", pressureHpa)
            self.altitudeText = String(format: "%.2f m", altitude)
            self.altimeterStatus = nil
        }
    }

    private func appendingSample(_ value: (Double, Double, Double), to currentSeries: [TripleAxisSample]) -> [TripleAxisSample] {
        let sample = TripleAxisSample(
            time: Date().timeIntervalSince(startDate),
            x: value.0,
            y: value.1,
            z: value.2
        )
        var series = currentSeries
        series.append(sample)

        let cutoff = max(0, sample.time - Self.chartWindow)
        if let firstVisibleIndex = series.firstIndex(where: { $0.time >= cutoff }), firstVisibleIndex > 0 {
            series.removeFirst(firstVisibleIndex)
        }

        if series.count > Self.maxSamples {
            series.removeFirst(series.count - Self.maxSamples)
        }

        return series
    }

    private func resetChartData() {
        attitudeSamples = []
        accelerometerSamples = []
        gyroscopeSamples = []
        magnetometerSamples = []
    }
}

extension DashboardViewModel {
    static var preview: DashboardViewModel {
        let viewModel = DashboardViewModel()
        viewModel.latitudeText = "37.334900"
        viewModel.longitudeText = "-122.009020"
        viewModel.pressureText = "1013.25 hPa"
        viewModel.altitudeText = "0.00 m"
        viewModel.locationStatus = nil
        viewModel.altimeterStatus = "Preview data"
        viewModel.attitudeStatus = nil
        viewModel.accelerometerStatus = nil
        viewModel.gyroscopeStatus = nil
        viewModel.magnetometerStatus = nil

        let previewPoints = stride(from: 0.0, through: 30.0, by: 0.5).map { t in
            TripleAxisSample(
                time: t,
                x: sin(t / 4.0) * 25.0,
                y: cos(t / 5.0) * 18.0,
                z: sin(t / 6.0) * 35.0
            )
        }

        viewModel.attitudeSamples = previewPoints
        viewModel.accelerometerSamples = previewPoints.map {
            TripleAxisSample(time: $0.time, x: $0.x / 5.0, y: $0.y / 5.0, z: $0.z / 5.0)
        }
        viewModel.gyroscopeSamples = previewPoints.map {
            TripleAxisSample(time: $0.time, x: $0.x / 30.0, y: $0.y / 30.0, z: $0.z / 30.0)
        }
        viewModel.magnetometerSamples = previewPoints.map {
            TripleAxisSample(time: $0.time, x: $0.x + 20.0, y: $0.y - 12.0, z: $0.z + 8.0)
        }
        return viewModel
    }
}
