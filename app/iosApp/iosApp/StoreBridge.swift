import Foundation
import Shared
import StoreKit
import UIKit

/// «Такт Плюс» through StoreKit 2: products with local prices, purchase, restore, and what this Apple ID owns now.
/// Only verified transactions count. In Xcode the scheme uses Takt.storekit, so purchases can be tried without
/// App Store Connect; the real products are made there before release (see iosApp/README.md).
final class StoreBridge: NSObject, IosStoreBridge {
    private var updates: Task<Void, Never>?

    /// The App Store's own rating sheet; it may show nothing (it is shown at most three times a year).
    func askForReview() {
        Task { @MainActor in
            guard let scene = UIApplication.shared.connectedScenes
                .first(where: { $0.activationState == .foregroundActive }) as? UIWindowScene else { return }
            AppStore.requestReview(in: scene)
        }
    }

    private static func main(_ work: @escaping () -> Void) { DispatchQueue.main.async(execute: work) }

    private static func period(_ p: Product) -> String {
        guard let unit = p.subscription?.subscriptionPeriod.unit else { return "" }
        switch unit {
        case .year: return "year"
        case .month: return "month"
        case .week: return "week"
        default: return "day"
        }
    }

    private static func trialDays(_ p: Product) -> Int32 {
        guard let offer = p.subscription?.introductoryOffer, offer.paymentMode == .freeTrial else { return 0 }
        let n = offer.period.value
        switch offer.period.unit {
        case .day: return Int32(n)
        case .week: return Int32(n * 7)
        case .month: return Int32(n * 30)
        case .year: return Int32(n * 365)
        @unknown default: return 0
        }
    }

    func products(ids: [String], done: @escaping ([IosProduct]) -> Void) {
        Task {
            let found = (try? await Product.products(for: ids)) ?? []
            let list = found.map {
                IosProduct(id: $0.id, title: $0.displayName, price: $0.displayPrice, period: StoreBridge.period($0), trialDays: StoreBridge.trialDays($0))
            }
            StoreBridge.main { done(list) }
        }
    }

    func buy(id: String, done: @escaping (String) -> Void) {
        Task {
            guard let product = try? await Product.products(for: [id]).first else {
                StoreBridge.main { done("failed") }
                return
            }
            let answer: String
            do {
                switch try await product.purchase() {
                case .success(let verification):
                    if case .verified(let transaction) = verification {
                        await transaction.finish()
                        answer = "bought"
                    } else {
                        answer = "failed"
                    }
                case .userCancelled: answer = "cancelled"
                case .pending: answer = "pending"
                @unknown default: answer = "failed"
                }
            } catch {
                answer = "failed"
            }
            StoreBridge.main { done(answer) }
        }
    }

    private static func current() async -> [String] {
        var ids: [String] = []
        for await result in Transaction.currentEntitlements {
            if case .verified(let t) = result, t.revocationDate == nil { ids.append(t.productID) }
        }
        return ids
    }

    func owned(done: @escaping ([String]) -> Void) {
        Task {
            let ids = await StoreBridge.current()
            StoreBridge.main { done(ids) }
        }
    }

    func restore(done: @escaping ([String]) -> Void) {
        Task {
            try? await AppStore.sync()
            let ids = await StoreBridge.current()
            StoreBridge.main { done(ids) }
        }
    }

    func listen(onChange: @escaping ([String]) -> Void) {
        updates?.cancel()
        updates = Task.detached {
            for await result in Transaction.updates {
                if case .verified(let t) = result { await t.finish() }
                let ids = await StoreBridge.current()
                StoreBridge.main { onChange(ids) }
            }
        }
    }
}
