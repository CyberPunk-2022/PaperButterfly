import Foundation
import ImageIO
import UIKit
import PaperButterflyCore

struct DraftImageAttachment: Identifiable, Hashable {
    let id: UUID
    var image: UIImage
    var mimeType: String
    var data: Data
    var transportData: Data? = nil
}

extension UserAttachmentPayload {
    var resolvedFileURL: URL {
        PersistedMessageImageAttachment(id: id, fileURL: fileURL, mimeType: mimeType).resolvedFileURL
    }
}

enum ImageAttachmentStore {
    /// Generated files live under the owning answer, not the separate media event.
    static func generatedImageURL(id: UUID, in turns: [TurnView]) -> URL? {
        for turn in turns.reversed() {
            guard let answer = turn.finalAnswer else { continue }
            for event in turn.mediaEvents {
                guard case .createdMedia(let media) = event.payload, media.id == id, media.kind == .image else { continue }
                return availableMediaURL(media, conversationID: answer.conversationId, messageID: answer.id)
            }
        }
        return nil
    }

    static func createdFile(_ media: CreatedMedia, conversationID: UUID, messageID: UUID) -> URL? {
        let directory = try? attachmentDirectory(conversationID: conversationID, messageID: messageID, create: false)
        return directory?.appendingPathComponent(media.id.uuidString).appendingPathExtension(media.kind == .image ? "png" : "mp4")
    }

    static func availableMediaURL(_ media: CreatedMedia, conversationID: UUID, messageID: UUID) -> URL? {
        if let file = createdFile(media, conversationID: conversationID, messageID: messageID),
           FileManager.default.fileExists(atPath: file.path) { return file }
        return media.remoteURL
    }

    static func saveCreatedMedia(_ media: CreatedMedia, bytes: Data? = nil, conversationID: UUID, messageID: UUID) async throws {
        let directory = try attachmentDirectory(conversationID: conversationID, messageID: messageID)
        guard let destination = createdFile(media, conversationID: conversationID, messageID: messageID) else {
            throw MediaGenerationClient.Failure("无法保存创作文件。")
        }
        if let bytes {
            try bytes.write(to: destination, options: .atomic)
        } else if let url = media.remoteURL {
            let (file, response) = try await URLSession.shared.download(from: url)
            defer { try? FileManager.default.removeItem(at: file) }
            guard (response as? HTTPURLResponse).map({ (200..<300).contains($0.statusCode) }) == true,
                  let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize,
                  (1...150 * 1024 * 1024).contains(size) else { return }
            try Task.checkCancellation()
            try FileManager.default.moveItem(at: file, to: directory.appendingPathComponent(destination.lastPathComponent))
        }
    }

    static func removeConversationFiles(_ id: UUID) {
        if let base = try? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                   appropriateFor: nil, create: false) {
            try? FileManager.default.removeItem(at: base.appendingPathComponent("MessageAttachments").appendingPathComponent(id.uuidString))
        }
    }

    static func removeMessageFiles(conversationID: UUID, messageID: UUID) {
        if let directory = try? attachmentDirectory(conversationID: conversationID, messageID: messageID, create: false) {
            try? FileManager.default.removeItem(at: directory)
        }
    }

    static func makeDraftAttachment(from data: Data) throws -> DraftImageAttachment {
        guard let image = UIImage(data: data) else {
            throw ImageAttachmentError.invalidImage
        }

        return try makeDraftAttachment(from: image)
    }

    static func makeDraftAttachment(from image: UIImage) throws -> DraftImageAttachment {
        guard let normalizedData = image.jpegData(compressionQuality: 0.88) else {
            throw ImageAttachmentError.encodingFailed
        }

        let source = CGImageSourceCreateWithData(normalizedData as CFData, nil)
        return DraftImageAttachment(
            id: UUID(),
            image: image,
            mimeType: "image/jpeg",
            data: normalizedData,
            transportData: try makeTransportData(from: source)
        )
    }

    static func transportAttachment(
        for attachment: ImageAttachment,
        preparedData: Data?
    ) throws -> ImageAttachment {
        var transport = attachment
        if let preparedData {
            transport.data = preparedData
        } else {
            let source = CGImageSourceCreateWithURL(attachment.fileURL as CFURL, nil)
            transport.data = try makeTransportData(from: source)
        }
        transport.mimeType = "image/jpeg"
        return transport
    }

    private static func makeTransportData(from source: CGImageSource?) throws -> Data {
        guard let source else {
            throw ImageAttachmentError.invalidImage
        }

        let maximumBytes = 640 * 1024
        for maximumEdge in [1600, 1200, 900, 640] {
            let options: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: maximumEdge
            ]
            guard let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
                throw ImageAttachmentError.invalidImage
            }

            let image = UIImage(cgImage: thumbnail)
            for quality: CGFloat in [0.85, 0.68] {
                if let data = image.jpegData(compressionQuality: quality), data.count <= maximumBytes {
                    return data
                }
            }
        }

        throw ImageAttachmentError.encodingFailed
    }

    static func persist(
        _ attachments: [DraftImageAttachment],
        conversationID: UUID,
        messageID: UUID
    ) throws -> [PersistedMessageImageAttachment] {
        try attachments.map { attachment in
            let directory = try attachmentDirectory(
                conversationID: conversationID,
                messageID: messageID
            )
            let fileURL = directory.appendingPathComponent("\(attachment.id.uuidString).jpg")

            try attachment.data.write(to: fileURL, options: [.atomic])
            guard FileManager.default.fileExists(atPath: fileURL.path) else {
                throw ImageAttachmentError.fileMissingAfterWrite(fileURL.lastPathComponent)
            }

            return PersistedMessageImageAttachment(
                id: attachment.id,
                fileURL: fileURL,
                mimeType: attachment.mimeType
            )
        }
    }

    private static func attachmentDirectory(
        conversationID: UUID,
        messageID: UUID,
        create: Bool = true
    ) throws -> URL {
        let baseDirectory = try FileManager.default.url(
            for: .applicationSupportDirectory,
            in: .userDomainMask,
            appropriateFor: nil,
            create: create
        )
        let directory = baseDirectory
            .appendingPathComponent("MessageAttachments", isDirectory: true)
            .appendingPathComponent(conversationID.uuidString, isDirectory: true)
            .appendingPathComponent(messageID.uuidString, isDirectory: true)

        if create { try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true) }
        return directory
    }
}

enum ImageAttachmentError: LocalizedError {
    case invalidImage
    case encodingFailed
    case fileMissingAfterWrite(String)

    var errorDescription: String? {
        switch self {
        case .invalidImage:
            "无法读取这张图片。"
        case .encodingFailed:
            "图片编码失败。"
        case let .fileMissingAfterWrite(fileName):
            "图片保存失败：\(fileName)"
        }
    }
}
