import SwiftUI

/// The sheet the avatar at the top of Photos opens: the account, backup, the library viewed, the
/// server. PLACEHOLDER: brief 11 builds it; until then it shows the first version's status screen.
struct AccountSheet: View {
    @Bindable var model: AppModel
    let state: LibraryState

    var body: some View {
        NavigationStack { StatusView(model: model) }
    }
}
