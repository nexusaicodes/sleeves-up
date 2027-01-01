import Foundation
import Shared
import StoreKit
import UIKit

/// The one-time sync purchase, as Android's `SyncPurchases`. A proof is the transaction's JWS, which the
/// server verifies with Apple; the transaction is finished only once the server has it.
@MainActor
protocol SyncPurchases: AnyObject {
    func price() async -> String?
    /// Runs Apple's purchase sheet, tied to the account; signed out there is none, and the server gives the
    /// purchase to the account that registers it.
    func buy(accountId: String?) async -> Bought
    /// The purchase this Apple Account holds, finished or not.
    func owned() async -> String?
    /// A purchase not yet finished: bought or approved, and never registered.
    func unfinished() async -> String?
    func finish(_ proof: String) async
    /// Hears each purchase completed outside `buy`: approved later, or made on another device.
    func listen(_ onPurchase: @escaping @MainActor (String) async -> Void)
    /// Apple's own refund form for the purchase.
    func requestRefund() async -> RefundRequest
}

enum RefundRequest {
    /// Apple has the request, from now or from before.
    case sent
    case cancelled
    case failed
}

enum Bought: Equatable {
    case purchased(proof: String)
    /// Nothing was charged: this Apple Account bought it before, and Apple handed it over again.
    case alreadyOwned(proof: String)
    case pending
    case cancelled
    case failed
}

enum SyncProduct {
    static let id = "sync_lifetime"
}

@MainActor
final class StorePurchases: SyncPurchases {
    /// How far a purchase's first date may lie behind Apple's signature for it to have been made just now.
    /// Both are Apple's times, so this device's clock plays no part.
    private static let justNow: TimeInterval = 10 * 60

    private var updates: Task<Void, Never>?

    deinit { updates?.cancel() }

    private func product() async -> Product? {
        await recorded("StorePurchases.product") { try await Product.products(for: [SyncProduct.id]).first } ?? nil
    }

    func price() async -> String? {
        guard let product = await product() else { return nil }
        return product.price.formatted(product.priceFormatStyle.locale(AppLocale.current))
    }

    func buy(accountId: String?) async -> Bought {
        guard let product = await product() else { return .failed }
        var options: Set<Product.PurchaseOption> = []
        if let accountId {
            guard let token = UUID(uuidString: accountId) else { return .failed }
            options.insert(.appAccountToken(token))
        }
        do {
            switch try await product.purchase(options: options) {
            case let .success(verification):
                guard case let .verified(transaction) = verification else { return .failed }
                let age = transaction.signedDate.timeIntervalSince(transaction.originalPurchaseDate)
                let proof = verification.jwsRepresentation
                return age > Self.justNow ? .alreadyOwned(proof: proof) : .purchased(proof: proof)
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
        guard let id = Self.transactionId(of: proof) else { return }
        for await result in Transaction.unfinished {
            if case let .verified(transaction) = result, transaction.id == id { await transaction.finish() }
        }
    }

    /// The transaction a proof is of. Apple may sign one transaction more than once, so its id tells it
    /// and never the signed text.
    static func transactionId(of proof: String) -> UInt64? {
        struct Payload: Decodable { let transactionId: String }
        let parts = proof.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 3 else { return nil }
        var text = parts[1].replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        text += String(repeating: "=", count: (4 - text.count % 4) % 4)
        guard let data = Data(base64Encoded: text),
              let payload = try? JSONDecoder().decode(Payload.self, from: data) else { return nil }
        return UInt64(payload.transactionId)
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

extension StorePurchases {
    func requestRefund() async -> RefundRequest {
        let scene = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }
        guard let scene, case let .verified(transaction) = await Transaction.latest(for: SyncProduct.id) else {
            return .failed
        }
        do {
            return try await transaction.beginRefundRequest(in: scene) == .success ? .sent : .cancelled
        } catch Transaction.RefundRequestError.duplicateRequest {
            return .sent
        } catch {
            Diagnostics.record("StorePurchases.requestRefund", error)
            return .failed
        }
    }
}

/// Registers a purchase the setup flow is not waiting for, as Android's `PurchaseSettler`: one approved
/// later, or paid just before the app was closed. Asked at every return to the foreground. Signed out, it
/// sends nothing and only says that a purchase completed.
@MainActor
final class PurchaseSettler {
    /// Hears that a purchase was registered, or completed while signed out.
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
        guard store.token != nil else {
            onSettled()
            return false
        }
        if store.guestPurchaseStatus != .duplicate { store.guestPurchaseStatus = nil }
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
