import Charts
import SwiftUI
import UIKit

struct ContentView: View {
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject var viewModel: DashboardViewModel
    private let autoStart: Bool

    init(viewModel: DashboardViewModel, autoStart: Bool = true) {
        _viewModel = ObservedObject(wrappedValue: viewModel)
        self.autoStart = autoStart
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    statusCard
                    TripleAxisChartCard(
                        title: "Roll / Pitch / Yaw",
                        unit: "deg",
                        samples: viewModel.attitudeSamples,
                        statusText: viewModel.attitudeStatus,
                        emptyState: "Waiting for motion data",
                        xLabel: "Roll",
                        yLabel: "Pitch",
                        zLabel: "Yaw"
                    )
                    TripleAxisChartCard(
                        title: "Acceleration XYZ",
                        unit: "m/s²",
                        samples: viewModel.accelerometerSamples,
                        statusText: viewModel.accelerometerStatus,
                        emptyState: "Accelerometer unavailable on this device",
                        xLabel: "Ax",
                        yLabel: "Ay",
                        zLabel: "Az"
                    )
                    TripleAxisChartCard(
                        title: "Gyroscope XYZ",
                        unit: "rad/s",
                        samples: viewModel.gyroscopeSamples,
                        statusText: viewModel.gyroscopeStatus,
                        emptyState: "Gyroscope unavailable on this device",
                        xLabel: "Gx",
                        yLabel: "Gy",
                        zLabel: "Gz"
                    )
                    TripleAxisChartCard(
                        title: "Magnetometer XYZ",
                        unit: "µT",
                        samples: viewModel.magnetometerSamples,
                        statusText: viewModel.magnetometerStatus,
                        emptyState: "Magnetometer unavailable on this device",
                        xLabel: "Mx",
                        yLabel: "My",
                        zLabel: "Mz"
                    )
                }
                .padding(16)
            }
            .navigationTitle("Sensor Dashboard")
            .background(Color(.systemGroupedBackground))
        }
        .onAppear {
            if autoStart {
                viewModel.start()
            }
        }
        .onDisappear {
            if autoStart {
                viewModel.stop()
            }
        }
        .onChange(of: scenePhase) { newPhase in
            guard autoStart else { return }
            switch newPhase {
            case .active:
                viewModel.start()
            default:
                viewModel.stop()
            }
        }
    }

    private var statusCard: some View {
        DashboardCard {
            VStack(alignment: .leading, spacing: 12) {
                Text("Location + Environment")
                    .font(.headline)

                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                    MetricValue(title: "Latitude", value: viewModel.latitudeText)
                    MetricValue(title: "Longitude", value: viewModel.longitudeText)
                    MetricValue(title: "Pressure", value: viewModel.pressureText)
                    MetricValue(title: "Baro Alt", value: viewModel.altitudeText)
                }

                if let locationStatus = viewModel.locationStatus {
                    StatusLine(text: locationStatus)
                }

                if let altimeterStatus = viewModel.altimeterStatus {
                    StatusLine(text: altimeterStatus)
                }

                if viewModel.showLocationSettingsButton {
                    Button("Open Location Settings") {
                        guard let url = URL(string: UIApplication.openSettingsURLString) else {
                            return
                        }
                        UIApplication.shared.open(url)
                    }
                    .buttonStyle(.bordered)
                }
            }
        }
    }
}

private struct TripleAxisChartCard: View {
    let title: String
    let unit: String
    let samples: [TripleAxisSample]
    let statusText: String?
    let emptyState: String
    let xLabel: String
    let yLabel: String
    let zLabel: String

    var body: some View {
        DashboardCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .firstTextBaseline) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title)
                            .font(.headline)
                        Text(unit)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }

                    Spacer()

                    if let statusText {
                        Text(statusText)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.trailing)
                    }
                }

                LegendRow(xLabel: xLabel, yLabel: yLabel, zLabel: zLabel)

                if samples.isEmpty {
                    Text(statusText ?? emptyState)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, minHeight: 180, alignment: .center)
                } else {
                    Chart {
                        ForEach(Array(samples.enumerated()), id: \.offset) { _, sample in
                            LineMark(
                                x: .value("Time", sample.time),
                                y: .value(xLabel, sample.x)
                            )
                            .foregroundStyle(.red)
                            .interpolationMethod(.linear)

                            LineMark(
                                x: .value("Time", sample.time),
                                y: .value(yLabel, sample.y)
                            )
                            .foregroundStyle(.green)
                            .interpolationMethod(.linear)

                            LineMark(
                                x: .value("Time", sample.time),
                                y: .value(zLabel, sample.z)
                            )
                            .foregroundStyle(.blue)
                            .interpolationMethod(.linear)
                        }
                    }
                    .chartXScale(domain: xDomain)
                    .chartXAxis {
                        AxisMarks(position: .bottom)
                    }
                    .chartYAxis {
                        AxisMarks(position: .leading)
                    }
                    .frame(height: 180)
                }
            }
        }
    }

    private var xDomain: ClosedRange<Double> {
        let latest = samples.last?.time ?? DashboardViewModel.chartWindow
        let lower = max(0, latest - DashboardViewModel.chartWindow)
        let upper = max(DashboardViewModel.chartWindow, latest)
        return lower...upper
    }
}

private struct DashboardCard<Content: View>: View {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            content
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

private struct MetricValue: View {
    let title: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.body.monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(Color(.tertiarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

private struct StatusLine: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.footnote)
            .foregroundStyle(.secondary)
    }
}

private struct LegendRow: View {
    let xLabel: String
    let yLabel: String
    let zLabel: String

    var body: some View {
        HStack(spacing: 12) {
            LegendItem(color: .red, label: xLabel)
            LegendItem(color: .green, label: yLabel)
            LegendItem(color: .blue, label: zLabel)
        }
        .font(.caption)
        .foregroundStyle(.secondary)
    }
}

private struct LegendItem: View {
    let color: Color
    let label: String

    var body: some View {
        HStack(spacing: 6) {
            Circle()
                .fill(color)
                .frame(width: 8, height: 8)
            Text(label)
        }
    }
}

#Preview {
    ContentView(viewModel: DashboardViewModel.preview, autoStart: false)
}
