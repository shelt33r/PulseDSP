import SwiftUI
import UIKit

struct PulseSimpleNavigationStack<Content: View>: View {
    private let content: () -> Content

    init(@ViewBuilder content: @escaping () -> Content) {
        self.content = content
    }

    var body: some View {
        if #available(iOS 16.0, *) {
            NavigationStack(root: content)
        } else {
            NavigationView(content: content)
                .navigationViewStyle(.stack)
        }
    }
}

struct PulseNavigationStack<Route: Hashable, Root: View, Destination: View>: View {
    @Binding var path: [Route]
    private let root: () -> Root
    private let destination: (Route) -> Destination

    init(
        path: Binding<[Route]>,
        @ViewBuilder root: @escaping () -> Root,
        @ViewBuilder destination: @escaping (Route) -> Destination
    ) {
        self._path = path
        self.root = root
        self.destination = destination
    }

    var body: some View {
        if #available(iOS 16.0, *) {
            NavigationStack(path: $path) {
                root()
                    .navigationDestination(for: Route.self, destination: destination)
            }
        } else {
            NavigationView {
                root()
                    .background(
                        PulseLegacyNavigationNode(
                            path: $path,
                            index: 0,
                            destination: destination
                        )
                    )
            }
            .navigationViewStyle(.stack)
        }
    }
}

private struct PulseLegacyNavigationNode<Route: Hashable, Destination: View>: View {
    @Binding var path: [Route]
    let index: Int
    let destination: (Route) -> Destination

    private var isActive: Binding<Bool> {
        Binding(
            get: { path.count > index },
            set: { newValue in
                if !newValue && path.count > index {
                    path.removeSubrange(index...)
                }
            }
        )
    }

    var body: some View {
        let nextView: AnyView = path.count > index
            ? AnyView(
                destination(path[index])
                    .background(
                        PulseLegacyNavigationNode(
                            path: $path,
                            index: index + 1,
                            destination: destination
                        )
                    )
            )
            : AnyView(EmptyView())

        NavigationLink(
            destination: nextView,
            isActive: isActive,
            label: { EmptyView() }
        )
        .hidden()
    }
}

extension View {
    @ViewBuilder
    func pulseHideNavigationBar() -> some View {
        if #available(iOS 16.0, *) {
            self.toolbar(.hidden, for: .navigationBar)
        } else {
            self.navigationBarHidden(true)
        }
    }

    @ViewBuilder
    func pulseHideScrollContentBackground() -> some View {
        if #available(iOS 16.0, *) {
            self.scrollContentBackground(.hidden)
        } else {
            self.onAppear {
                UITableView.appearance().backgroundColor = .clear
                UITextView.appearance().backgroundColor = .clear
            }
        }
    }

    @ViewBuilder
    func pulseDisableAutocorrection() -> some View {
        if #available(iOS 16.0, *) {
            self.autocorrectionDisabled()
        } else {
            self.disableAutocorrection(true)
        }
    }

    @ViewBuilder
    func pulseCompactSheet(height: CGFloat) -> some View {
        if #available(iOS 16.0, *) {
            self
                .presentationDetents([.height(height)])
                .presentationDragIndicator(.visible)
        } else {
            self
        }
    }

    @ViewBuilder
    func pulseScrollDisabled(_ disabled: Bool) -> some View {
        if #available(iOS 16.0, *) {
            self.scrollDisabled(disabled)
        } else {
            self
        }
    }
}
