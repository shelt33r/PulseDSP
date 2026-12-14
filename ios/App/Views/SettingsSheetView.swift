import SwiftUI

struct SettingsSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    var body: some View {
        NavigationStack {
            List {
                Section("Медиатека и файлы") {
                    Button {
                        library.openInFilesApp()
                    } label: {
                        Label("Открыть папку в «Файлах»", systemImage: "folder")
                            .foregroundColor(PulseTheme.accent)
                    }

                    Button {
                        library.rescan()
                    } label: {
                        Label("Пересканировать медиатеку", systemImage: "arrow.clockwise")
                            .foregroundColor(.white)
                    }

                    Button(role: .destructive) {
                        library.clearArtworkCache()
                    } label: {
                        Label("Очистить кэш обложек", systemImage: "trash")
                    }
                }

                Section("Аудиодвижок (C++17 Core Audio)") {
                    infoRow("Движок", "AudioUnit RemoteIO + ExtAudioFile")
                    infoRow("Частота вывода", "\(Int(playback.hardwareSampleRate)) Hz")
                    infoRow("Текущий буфер I/O", String(format: "%.1f мс", playback.actualIOBufferMs))
                    infoRow("AUv3 RoughRider3", auv3Label)
                    infoRow("Треков в базе", "\(library.tracks.count)")
                }

                Section("О приложении") {
                    infoRow("Версия", "PulseDSP 1.0")
                    infoRow("Bundle ID", "dev.shelt33r.PulseDSP")
                }
            }
            .scrollContentBackground(.hidden)
            .background(PulseTheme.background.ignoresSafeArea())
            .navigationTitle("Настройки")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Готово") { dismiss() }
                        .foregroundColor(PulseTheme.accent)
                }
            }
        }
    }

    private var auv3Label: String {
        switch playback.auv3Status {
        case .available:    return "Установлен (In-Process)"
        case .notInstalled: return "Не установлен (Активен C++)"
        case .loadFailed:   return "Ошибка загрузки (Активен C++)"
        case .notChecked:   return "Проверка..."
        @unknown default: return "Неизвестно"
        }
    }

    private func infoRow(_ title: String, _ value: String) -> some View {
        HStack {
            Text(title)
                .foregroundColor(.white)
            Spacer()
            Text(value)
                .font(.system(size: 14, weight: .medium).monospacedDigit())
                .foregroundColor(PulseTheme.secondaryText)
        }
    }
}
