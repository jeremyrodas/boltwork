import BoltworkKit
import SwiftUI

/// Creating or editing an item. Changes are only saved on Save; the previous version goes into history.
struct ItemEditorView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Binding private var selection: String?

    private let itemID: String?
    @State private var content: ItemContent
    @State private var vaultID: String
    @State private var urls: [EditableURL]
    @State private var tagsText: String
    @State private var confirmingDiscard = false
    /// The website the icon was fetched for; nil with an icon means the person chose it.
    @State private var iconHost: String?
    /// "Remove Logo" was used for this site, so it isn't fetched again during this edit.
    @State private var logoRemovedFor: String?
    @FocusState private var titleFocused: Bool
    @AppStorage(AppSettings.downloadIcons) private var downloadIcons = false
    private let original: ItemContent
    private let originalIconHost: String?

    init(newItemOf category: ItemCategory, defaultVaultID: String, selection: Binding<String?>) {
        let blank = ItemTemplate.blankContent(category)
        itemID = nil
        original = blank
        originalIconHost = nil
        _selection = selection
        _content = State(initialValue: blank)
        _vaultID = State(initialValue: defaultVaultID)
        _urls = State(initialValue: category.template.hasURLs ? [EditableURL()] : [])
        _tagsText = State(initialValue: "")
    }

    init(editing item: Item, selection: Binding<String?>) {
        itemID = item.id
        original = item.content
        originalIconHost = item.iconHost
        _iconHost = State(initialValue: item.iconHost)
        _selection = selection
        _content = State(initialValue: item.content)
        _vaultID = State(initialValue: item.vaultId)
        _urls = State(initialValue: item.content.urls.map(EditableURL.init))
        _tagsText = State(initialValue: item.content.tags.joined(separator: ", "))
    }

    private var edited: ItemContent {
        var c = content
        c.urls = urls.map(\.itemURL).filter { !$0.url.isEmpty }
        c.tags = tagsText.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        return c
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack(spacing: 12) {
                        ItemIcon(category: content.category, icon: content.icon, size: 36)
                        TextField("Title", text: $content.title, prompt: Text(content.category.displayName))
                            .font(.title3)
                            .accessibilityLabel("Title")
                            .focused($titleFocused)
                            .onSubmit(fillKnownWebsite)
                    }
                    if content.icon != nil {
                        Button("Remove Logo", systemImage: "xmark.circle", role: .destructive) {
                            if let iconHost { logoRemovedFor = iconHost }
                            content.icon = nil
                            iconHost = nil
                        }
                    }
                    if model.vaults.count > 1 {
                        Picker("Vault", selection: $vaultID) {
                            ForEach(model.vaults) { Text($0.name).tag($0.id) }
                        }
                    }
                }
                Section {
                    ForEach($content.fields) { $field in
                        EditableFieldRow(field: $field, isCustom: !content.category.template.fields.contains { $0.id == field.id })
                    }
                    .onDelete { content.fields.remove(atOffsets: $0) }
                    AddFieldMenu(fields: $content.fields)
                    if content.category == .sshKey {
                        SSHKeyActions(fields: $content.fields)
                    }
                }
                ForEach($content.sections) { $section in
                    Section(section.title) {
                        ForEach($section.fields) { $field in
                            EditableFieldRow(field: $field, isCustom: true)
                        }
                        .onDelete { section.fields.remove(atOffsets: $0) }
                    }
                }
                if content.category.template.hasURLs || !urls.isEmpty {
                    Section("Websites") {
                        ForEach($urls) { $url in
                            VStack(alignment: .leading, spacing: 6) {
                                TextField("Website", text: $url.url, prompt: Text("example.com"))
                                    .textContentType(.URL)
                                    .keyboard(.url)
                                    .plainTextEntry()
                                if content.category == .login, let choices = ItemURL.matchChoices(for: url.url) {
                                    Picker("Where to fill", selection: $url.onlyThisHost) {
                                        Text(choices.anywhere).tag(false)
                                        Text(choices.onlyHere).tag(true)
                                    }
                                    .labelsHidden()
                                    .pickerStyle(.menu)
                                    .font(.footnote)
                                }
                            }
                        }
                        .onDelete { urls.remove(atOffsets: $0) }
                        Button("Add Website", systemImage: "plus") { urls.append(EditableURL()) }
                    }
                }
                Section("Notes") {
                    TextField("Notes", text: $content.notes, axis: .vertical)
                        .lineLimit(4...)
                }
                Section {
                    TextField("Tags", text: $tagsText, prompt: Text("work, finance/banks"))
                        .plainTextEntry()
                } header: {
                    Text("Tags")
                } footer: {
                    Text("Separate tags with commas. Use a slash to nest them.")
                }
            }
            .formStyle(.grouped)
            .navigationTitle(itemID == nil ? "New \(content.category.displayName)" : "Edit Item")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", action: cancel)
                        .confirmationDialog("Discard your changes?", isPresented: $confirmingDiscard) {
                            Button("Discard Changes", role: .destructive) { dismiss() }
                        }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", action: save)
                        .keyboardShortcut("s")
                }
            }
            .interactiveDismissDisabled(changed)
            .onChange(of: titleFocused) { if !titleFocused { fillKnownWebsite() } }
            // The website's logo, fetched once typing pauses on a new address.
            .task(id: websiteHost) { await fetchLogo(for: websiteHost) }
        }
        #if os(macOS)
        .frame(minWidth: 480, minHeight: 560)
        #endif
    }

    private var changed: Bool { edited != original || iconHost != originalIconHost }

    private var websiteHost: String { SiteIcons.host(of: edited) }

    private func fetchLogo(for host: String) async {
        if host.isEmpty {
            // The website was removed: so is the logo that came from it.
            if iconHost != nil { content.icon = nil; iconHost = nil }
            return
        }
        let chosen = content.icon != nil && iconHost == nil
        guard downloadIcons, !chosen, iconHost != host, logoRemovedFor != host else { return }
        try? await Task.sleep(for: .milliseconds(700))
        guard !Task.isCancelled else { return }
        let logo = await SiteIcons.logo(for: "https://\(host)")
        guard !Task.isCancelled, websiteHost == host, !(content.icon != nil && iconHost == nil) else { return }
        content.icon = logo
        iconHost = logo == nil ? nil : host
    }

    /// A title like "Netflix" with no website yet gets netflix.com.
    private func fillKnownWebsite() {
        guard content.category.template.hasURLs, urls.allSatisfy({ $0.url.trimmingCharacters(in: .whitespaces).isEmpty }),
              let site = KnownSites.website(forName: content.title) else { return }
        if urls.isEmpty { urls.append(EditableURL()) }
        urls[0].url = "https://\(site)"
    }

    private func cancel() {
        if changed { confirmingDiscard = true } else { dismiss() }
    }

    private func save() {
        guard let saved = model.saveItem(id: itemID, vaultId: vaultID, content: edited, iconHost: .some(content.icon == nil ? nil : iconHost)) else { return }
        selection = saved.id
        dismiss()
    }
}
