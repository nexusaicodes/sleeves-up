import Foundation
import StoreKit

/// The one purchase, sync for good, as Android's `SyncPurchases`. `StorePurchases` is StoreKit 2;
/// tests stand up a fake. A purchase is tied to the account (`appAccountToken` is the account id,
/// a UUID), and its proof is the signed transaction, which the server verifies with the App Store
/// (`docs/sync-api.md`). A transaction is finished only once the server has it.
@MainActor
protocol SyncPurchases: AnyObject {
    /// The price as the App Store shows it, in the app's language; nil when the store is out of reach.
    func price() async -> String?
    func buy(accountId: String) async -> Bought
    /// A purchase this Apple Account already holds, as its proof: "Restore purchase".
    func owned() async -> String?
    /// Marks the purchase whose proof the server accepted as delivered.
    func finish(_ proof: String) async
    /// Calls `onPurchase` with the proof of each purchase that completes outside `buy`: one approved
    /// later (Ask to Buy, a slow payment method) or made on another device of this Apple Account.
    func listen(_ onPurchase: @escaping @MainActor (String) async -> Void)
}

enum Bought: Equatable {
    case purchased(proof: String)
    /// Waiting on approval or a slow payment method; it arrives through `listen`.
    case pending
    case cancelled
    case failed
}

enum SyncProduct {
    /// The non-consumable in App Store Connect; the same id as Android's Play product.
    static let id = "sync_lifetime"
}

@MainActor
final class StorePurchases: SyncPurchases {
    private var updates: Task<Void, Never>?

    deinit { updates?.cancel() }

    private func product() async -> Product? {
        try? await Product.products(for: [SyncProduct.id]).first
    }

    func price() async -> String? {
        guard let product = await product() else { return nil }
        return product.price.formatted(product.priceFormatStyle.locale(AppLocale.current))
    }

    func buy(accountId: String) async -> Bought {
        guard let product = await product(), let token = UUID(uuidString: accountId) else { return .failed }
        do {
            switch try await product.purchase(options: [.appAccountToken(token)]) {
            case let .success(verification):
                guard case .verified = verification else { return .failed }
                return .purchased(proof: verification.jwsRepresentation)
            case .pending:
                return .pending
            case .userCancelled:
                return .cancelled
            @unknown default:
                return .failed
            }
        } catch {
            return .failed
        }
    }

    func owned() async -> String? {
        for await result in Transaction.currentEntitlements {
            if case let .verified(transaction) = result, transaction.productID == SyncProduct.id {
                return result.jwsRepresentation
            }
        }
        return nil
    }

    func finish(_ proof: String) async {
        for await result in Transaction.unfinished where result.jwsRepresentation == proof {
            if case let .verified(transaction) = result { await transaction.finish() }
        }
    }

    func listen(_ onPurchase: @escaping @MainActor (String) async -> Void) {
        updates?.cancel()
        updates = Task {
            for await result in Transaction.updates {
                if case let .verified(transaction) = result, transaction.productID == SyncProduct.id {
                    await onPurchase(result.jwsRepresentation)
                }
            }
        }
    }
}
