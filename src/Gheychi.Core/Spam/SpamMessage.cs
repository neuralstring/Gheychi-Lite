namespace Gheychi.Core.Spam;

public sealed record SpamMessage(
    long Id,
    string Address,
    string Body,
    DateTime Timestamp,
    int SubId,
    float Score,
    int ModelVersion,
    // The threshold in force when the message was judged; 0 for messages stored before it was recorded.
    float Threshold = 0,
    // The history scan that moved it here; 0 for a message caught as it arrived.
    long ScanId = 0,
    // Only scanned messages preserve their previous unread state when restored.
    bool Unread = false,
    long SentMillis = 0
);
