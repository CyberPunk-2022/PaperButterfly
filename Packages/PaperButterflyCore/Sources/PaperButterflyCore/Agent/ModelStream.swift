import Foundation

private typealias EventStream = AsyncThrowingStream<ChatStreamEvent, Error>

/// Both execution paths use the same cancellation and completion semantics.
private func makeStream(_ run: @escaping @Sendable (EventStream.Continuation) async throws -> ModelReply) -> EventStream {
    EventStream { continuation in
        let task = Task {
            do {
                let reply = try await run(continuation)
                try Task.checkCancellation()
                continuation.yield(.completed(usage: reply.usage, stoppedNormally: reply.finishReason == "stop"))
                continuation.finish()
            } catch is CancellationError {
                continuation.finish()
            } catch let error as ProviderError {
                continuation.finish(throwing: error)
            } catch {
                continuation.finish(throwing: ProviderError.transport(error.localizedDescription))
            }
        }
        continuation.onTermination = { _ in task.cancel() }
    }
}

public extension AgentLoop {
    func stream(request: ChatRequest) -> AsyncThrowingStream<ChatStreamEvent, Error> {
        makeStream { continuation in
            try await run(request) { continuation.yield($0) }
        }
    }
}

public extension ModelClient {
    /// Tool-free requests for titles, vision, character chat and card repair.
    func stream(request: ChatRequest) -> AsyncThrowingStream<ChatStreamEvent, Error> {
        makeStream { continuation in
            var step = ModelStep(request: request)
            do {
                return try await sample(step) { continuation.yield($0) }
            } catch ModelRejection.reasoning where request.reasoningPreference == .lowestSupported {
                step.request.reasoningPreference = .providerDefault
                return try await sample(step) { continuation.yield($0) }
            }
        }
    }
}
