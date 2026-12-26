import Shared
import StoreKitTest
import Testing
@testable import S2

/// What the paywall reads about the products, before and after StoreKit returns `S2.storekit`'s.
@MainActor
struct StoreKitManagerTests {
    private func makeStore() -> StoreKitManager {
        let graph = makeTestGraph()
        return StoreKitManager(entitlements: graph.storeEntitlements, analytics: graph.monetisationAnalytics)
    }

    @Test func offersNothingUntilTheProductsLoad() async throws {
        let session = try SKTestSession(configurationFileNamed: "S2")
        let store = makeStore()

        #expect(store.lifetimePrice == nil)
        #expect(!store.trialOffered)

        await store.loadProducts()

        #expect(store.lifetimePrice == "$14.99")
        #expect(store.trialOffered)
        withExtendedLifetime(session) {}
    }

    @Test func aScreenshotPriceStandsInForTheProductsUntilCleared() {
        let store = makeStore()

        store.showScreenshotPrice("$9.99")
        #expect(store.lifetimePrice == "$9.99")
        #expect(store.trialOffered)

        store.showScreenshotPrice(nil)
        #expect(store.lifetimePrice == nil)
        #expect(!store.trialOffered)
    }
}
