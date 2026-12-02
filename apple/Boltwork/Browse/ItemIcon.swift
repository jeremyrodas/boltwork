import BoltworkKit
import SwiftUI

/// The item's logo when it has one, otherwise its category symbol on a tinted rounded square.
struct ItemIcon: View {
    let category: ItemCategory
    var icon: String? = nil
    var size = 32.0

    init(category: ItemCategory, icon: String? = nil, size: Double = 32) {
        self.category = category
        self.icon = icon
        self.size = size
    }

    init(_ item: Item, size: Double = 32) {
        self.init(category: item.category, icon: item.content.icon, size: size)
    }

    var body: some View {
        Group {
            if let logo = SiteIcons.image(icon) {
                Image(decorative: logo, scale: 1)
                    .resizable()
                    .interpolation(.high)
                    .frame(width: size, height: size)
                    .clipShape(.rect(cornerRadius: size * 0.25))
                    .overlay(RoundedRectangle(cornerRadius: size * 0.25).strokeBorder(.quaternary, lineWidth: 0.5))
            } else {
                Image(systemName: category.symbol)
                    .font(.system(size: size * 0.5))
                    .foregroundStyle(.white)
                    .frame(width: size, height: size)
                    .background(category.tint.gradient, in: .rect(cornerRadius: size * 0.25))
            }
        }
        .accessibilityHidden(true)
    }
}
