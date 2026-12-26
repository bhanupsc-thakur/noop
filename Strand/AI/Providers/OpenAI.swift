import Foundation
import StrandAnalytics

struct OpenAIClient: AIProviderClient {

    func send(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession
    ) async throws -> String {
        var wire: [[String: Any]] = [["role": "system", "content": systemPrompt]]
        for m in messages { wire.append(["role": m.role.rawValue, "content": m.content]) }

        let preferModern = openAIPrefersModernParams(model: model)
        do {
            return try await chat(key: key, model: model, wire: wire, modernParams: preferModern, session: session)
        } catch let AICoachError.server(code, detail) where code == 400 && shouldRetryOpenAIModernParams(detail: detail) {
            return try await chat(key: key, model: model, wire: wire, modernParams: !preferModern, session: session)
        }
    }

    /// K1: Stream via `stream: true`. Uses modern params (`max_completion_tokens`, no `temperature`)
    /// upfront for GPT-5+/o-series models and retries once with the alternate parameter shape on a
    /// parameter-rejection HTTP 400. Byte-parity pin in `SseDeltasTests.openAiReassembleMatchesFullReply`.
    func stream(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession,
        onDelta: (String) -> Void
    ) async throws {
        var wire: [[String: Any]] = [["role": "system", "content": systemPrompt]]
        for m in messages { wire.append(["role": m.role.rawValue, "content": m.content]) }

        let preferModern = openAIPrefersModernParams(model: model)
        do {
            try await streamChat(key: key, model: model, wire: wire, modernParams: preferModern, session: session, onDelta: onDelta)
        } catch let AICoachError.server(code, detail) where code == 400 && shouldRetryOpenAIModernParams(detail: detail) {
            try await streamChat(key: key, model: model, wire: wire, modernParams: !preferModern, session: session, onDelta: onDelta)
        }
    }

    func fetchModels(key: String, session: URLSession) async throws -> [String] {
        var req = URLRequest(url: AIProvider.openAI.modelsEndpoint)
        req.httpMethod = "GET"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")

        return parseModels(try await performRequest(req, session: session))
    }

    /// Pure: unwrap the `/models` body into chat-capable ids (gpt*/o*). No network — unit-tested.
    func parseModels(_ json: [String: Any]) -> [String] {
        guard let list = json["data"] as? [[String: Any]] else { return [] }
        return list.compactMap { row in
            guard let id = row["id"] as? String, !id.isEmpty else { return nil }
            return (id.hasPrefix("gpt") || id.hasPrefix("o")) ? id : nil
        }
    }

    // MARK: Private

    private func buildRequest(
        key: String,
        model: String,
        wire: [[String: Any]],
        modernParams: Bool,
        stream: Bool
    ) throws -> URLRequest {
        var body: [String: Any] = ["model": model, "messages": wire]
        if stream { body["stream"] = true }
        // #1074: 900 truncated detailed coaching replies mid-sentence; 4096 lets a full multi-section
        // reply complete (a cap, not a target — the system prompt keeps it short). Matches Gemini + Android.
        if modernParams {
            body["max_completion_tokens"] = 4096
        } else {
            body["temperature"] = 0.6
            body["max_tokens"] = 4096
        }

        var req = URLRequest(url: AIProvider.openAI.endpoint)
        req.httpMethod = "POST"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        return req
    }

    private func streamChat(
        key: String,
        model: String,
        wire: [[String: Any]],
        modernParams: Bool,
        session: URLSession,
        onDelta: (String) -> Void
    ) async throws {
        let req = try buildRequest(key: key, model: model, wire: wire, modernParams: modernParams, stream: true)
        try await performStreamingRequest(req, session: session) { payload in
            if let delta = SseDeltas.openAiDelta(payload) {
                onDelta(delta)
            }
        }
    }

    /// `modernParams`: use `max_completion_tokens`, drop `temperature` — required by reasoning models.
    private func chat(
        key: String,
        model: String,
        wire: [[String: Any]],
        modernParams: Bool,
        session: URLSession
    ) async throws -> String {
        let req = try buildRequest(key: key, model: model, wire: wire, modernParams: modernParams, stream: false)
        let json = try await performRequest(req, session: session)
        guard let choices = json["choices"] as? [[String: Any]],
              let first = choices.first,
              let message = first["message"] as? [String: Any],
              let content = (message["content"] as? String)?
                  .trimmingCharacters(in: .whitespacesAndNewlines), !content.isEmpty else {
            throw emptyReplyError(json)   // #1074: surface the provider's real error if the 200 body has one
        }
        if (first["finish_reason"] as? String)?.lowercased() == "length" {
            return content + CustomClient.truncationNote
        }
        return content
    }
}
