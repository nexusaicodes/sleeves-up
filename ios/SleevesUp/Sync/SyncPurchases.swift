import Foundation
import Shared
import StoreKit

/// The one-time sync purchase, as Android's `SyncPurchases`. A proof is the transaction's JWS, which the
/// server verifies with Apple; the transaction is finished only once the server has it.
@MainActor
protocol SyncPurchases: AnyObject {
    func price() async -> String?
    func buy(accountId: String) async -> Bought
    /// The purchase this Apple Account holds, finished or not.
    func owned() async -> String?
    /// A purchase not yet finished: bought or approved, and never registered.
    func unfinished() async -> String?
    func finish(_ proof: String) async
    /// Hears each purchase completed outside `buy`: approved later, or made on another device.
    func listen(_ onPurchase: @escaping @MainActor (String) async -> Void)
}

enum Bought: Equatable {
    case purchased(proof: String)
    case pending
    case cancelled
    case failed
}

enum SyncProduct {
    static let id = "sync_lifetime"
}

@MainActor
final class StorePurchases: SyncPurchases {
    private var updates: Task<Void, Never>?

    deinit { updates?.cancel() }

    private func product() async -> Product? {
        await recorded("StorePurchases.product") { try await Product.products(for: [SyncProduct.id]).first } ?? nil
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
            Diagnostics.record("StorePurchases.buy", error)
            return .failed
        }
    }

    func owned() async -> String? { await Self.first(in: Transaction.currentEntitlements) }

    func unfinished() async -> String? { await Self.first(in: Transaction.unfinished) }

    private static func first(in transactions: Transaction.Transactions) async -> String? {
        for await result in transactions {
            if case let .verified(transaction) = result, transaction.productID == SyncProduct.id,
               transaction.revocationDate == nil {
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
                if case let .verified(transaction) = result, transaction.productID == SyncProduct.id,
                   transaction.revocationDate == nil {
                    await onPurchase(result.jwsRepresentation)
                }
            }
        }
    }
}

/// Registers a purchase the setup flow is not waiting for, as Android's `PurchaseSettler`: one approved
/// later, or paid just before the app was closed. Asked at every return to the foreground.
@MainActor
final class PurchaseSettler {
    /// Hears that a purchase was registered.
    var onSettled: () -> Void = {}

    private let account: SyncAccount
    private let store: DeviceStore
    private let purchases: SyncPurchases
    private var listening = false

    init(account: SyncAccount, store: DeviceStore, purchases: SyncPurchases) {
        self.account = account
        self.store = store
        self.purchases = purchases
    }

    func settleSoon() {
        if !listening {
            listening = true
            purchases.listen { [weak self] proof in _ = await self?.settle(proof) }
        }
        Task { await settleUnfinished() }
    }

    @discardableResult
    func settleUnfinished() async -> Bool {
        guard store.token != nil, let proof = await purchases.unfinished() else { return false }
        return await settle(proof)
    }

    private func settle(_ proof: String) async -> Bool {
        do {
            let held = try await account.ask { try await $0.settlePurchase(productId: SyncProduct.id, proof: proof) }
            guard held.boolValue else { return false }
        } catch {
            // Cancel, on a flow waiting on this, is no failure.
            if !Task.isCancelled { Diagnostics.record("PurchaseSettler.settle", error) }
            return false
        }
        await purchases.finish(proof)
        onSettled()
        return true
    }
}
