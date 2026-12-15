import SwiftUI

struct SettingsSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var playback: PlaybackController

    var onOpenFolderPicker: (() -> Void)? = nil

    var body: some View {
        NavigationStack {
            List {
                Section("Медиатека и папки") {
                    if let onOpenFolderPicker = onOpenFolderPicker {
                        Button {
                            onOpenFolderPicker()
                        } label: {
                            Label("Добавить папку с музыкой", systemImage: "folder.badge.plus")
                                .foregroundColor(PulseTheme.accent)
                        }
                    }

                    ForEach(library.linkedFolders) { folder in
                        HStack {
                            Label(folder.displayName, systemImage: "folder.fill")
                                .foregroundColor(.white)
                            Spacer()
                            Button(role: .destructive) {
                                library.removeMusicFolder(id: folder.id)
                            } label: {
                                Image(systemName: "trash")
                                    .foregroundColor(.red.opacity(0.85))
                            }
                            .buttonStyle(.borderless)
                        }
                    }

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
                    infoRow("Версия", appVersionLabel)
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

    private var appVersionLabel: String {
        let info = Bundle.main.infoDictionary
        let display = (info?["PulseDSPDisplayVersion"] as? String)
            .flatMap { $0.isEmpty ? nil : $0 }
            ?? (info?["CFBundleShortVersionString"] as? String)
            ?? "1.0.0-local"
        let build = info?["CFBundleVersion"] as? String ?? "1"
        return "PulseDSP \(display) (\(build))"
    }

    private var auv3Label: String {
        switch playback.auv3Status {
        case .available:    return "Установлен (AUv3)"
        case .notInstalled: return "Не установлен (Fallback C++)"
        case .loadFailed:   return "Ошибка загрузки (Fallback C++)"
        case .notChecked:   return "Проверка..."
        @unknown default:   return "Неизвестно"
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
