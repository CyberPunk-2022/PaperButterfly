import Foundation

struct WebPageExcerpt {
    let text: String
    let selection: WebPageFetchResult.Selection?

    private static let sectionBytes = 1_000
    private static let turnTextBytes = 12_000
    private static let terms = try! NSRegularExpression(pattern: #"\p{sc=Han}+|[a-z][a-z0-9_-]*|[0-9]+"#)
    private static let stopWords: Set<String> = [
        "the", "and", "this", "that", "from", "with", "about", "what", "which", "when", "where", "please",
        "read", "summarize", "summary", "page", "article", "section", "explain",
        "全文", "全篇", "整篇", "网页", "文章", "这篇", "这个", "总结", "概括", "一下", "阅读", "链接", "什么", "哪些"
    ]

    static func make(from text: String, question: String, pageCount: Int) -> Self {
        let byteLimit = turnTextBytes / min(max(pageCount, 1), 3)
        guard text.utf8.count > byteLimit else { return Self(text: text, selection: nil) }
        let sections = split(text)
        let terms = questionTerms(in: question)
        let ranked = sections.enumerated().compactMap { index, section -> (index: Int, score: Int)? in
            let normalized = section.lowercased()
            let score = terms.reduce(0) { $0 + (normalized.contains($1) ? 1 : 0) }
            return score > 0 ? (index, score) : nil
        }.sorted { $0.score == $1.score ? $0.index < $1.index : $0.score > $1.score }

        // Reserve space for locations across the whole page, including its conclusion.
        // The remaining slots go to passages that match the current question.
        let slots = min(sections.count, byteLimit / (sectionBytes + 64))
        let coverage = max(2, slots - min(ranked.count, slots * 2 / 3))
        var selected = Set((0..<coverage).map { $0 * (sections.count - 1) / (coverage - 1) })
        for match in ranked where selected.count < slots {
            selected.insert(match.index)
        }
        let excerpts = selected.sorted().map { "[正文第 \($0 + 1) 段]\n\(sections[$0])" }
        return Self(text: excerpts.joined(separator: "\n\n"), selection: .init(included: selected.count, total: sections.count))
    }

    private static func split(_ text: String) -> [String] {
        let bytes = Array(text.utf8)
        var sections: [String] = []
        var start = 0
        while start < bytes.count {
            var end = min(start + sectionBytes, bytes.count)
            if end < bytes.count {
                while bytes[end] & 0xc0 == 0x80 { end -= 1 }
                let tail = bytes[(start + sectionBytes / 2)..<end]
                if let boundary = tail.lastIndex(of: 10) ?? tail.lastIndex(of: 32) {
                    end = boundary + 1
                }
            }
            let section = String(decoding: bytes[start..<end], as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
            if !section.isEmpty { sections.append(section) }
            start = end
        }
        return sections
    }

    private static func questionTerms(in question: String) -> Set<String> {
        let query = question.lowercased()
        var result: Set<String> = []
        terms.enumerateMatches(in: query, range: NSRange(query.startIndex..., in: query)) { match, _, stop in
            guard let match, let range = Range(match.range, in: query) else { return }
            let word = query[range]
            if word.utf8.first.map({ $0 < 128 }) == true {
                if word.count >= 2, word.count <= 48, !stopWords.contains(String(word)) {
                    result.insert(String(word))
                }
            } else {
                for (first, second) in zip(word, word.dropFirst()) {
                    let term = String([first, second])
                    if !stopWords.contains(term) { result.insert(term) }
                    if result.count >= 40 { break }
                }
            }
            if result.count >= 40 { stop.pointee = true }
        }
        return result
    }
}
