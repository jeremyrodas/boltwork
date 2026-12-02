import SwiftUI

/// Light or dark mode, or follow the system; and website logos on logins.
struct AppearanceSettingsSection: View {
    @Environment(AppModel.self) private var model
    @AppStorage(AppSettings.appearance) private var appearance = Appearance.system
    @AppStorage(AppSettings.downloadIcons) private var downloadIcons = false

    var body: some View {
        Section("Appearance") {
            Picker("Appearance", selection: $appearance) {
                ForEach(Appearance.allCases) { Text($0.label).tag($0) }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
        }
        Section {
            Toggle("Website logos", isOn: $downloadIcons)
                .onChange(of: downloadIcons) { if downloadIcons { model.fillSiteIcons() } }
        } footer: {
            Text("Gets each login\u{2019}s logo from its own website and saves it with the login, so it syncs and shows offline. Each website sees one request from this device when Boltwork fetches its logo; no other service is involved.")
        }
    }
}
