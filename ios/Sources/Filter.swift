import Foundation

struct Filter: Codable, Equatable {
    enum When: String, Codable, CaseIterable, Identifiable {
        case all = "Any time", day = "1 day", week = "1 week", month = "1 month", quarter = "3 months"
        case half = "6 months", year = "1 year", custom = "Custom"
        var id: String { rawValue }

        /// The earliest date a preset includes.
        var start: Date? {
            let step: (Calendar.Component, Int)
            switch self {
            case .day: step = (.day, -1)
            case .week: step = (.day, -7)
            case .month: step = (.month, -1)
            case .quarter: step = (.month, -3)
            case .half: step = (.month, -6)
            case .year: step = (.year, -1)
            case .all, .custom: return nil
            }
            return Calendar.current.date(byAdding: step.0, value: step.1, to: Date())
        }
    }
    var photos = true
    var videos = true
    var excluded: Set<String> = []
    var when: When = .all
    var from = Calendar.current.date(byAdding: .month, value: -1, to: Date()) ?? Date()
    var to = Date()

    var isDefault: Bool { photos && videos && excluded.isEmpty && when == .all }

    /// Type, date and folder. Camera vs Downloads is only decided here if both are off.
    func matches(_ item: Item) -> Bool {
        if item.isVideo ? !videos : !photos { return false }
        if when != .all {
            guard let date = item.asset.creationDate else { return false }
            let cal = Calendar.current
            if when == .custom {
                let end = cal.date(byAdding: .day, value: 1, to: cal.startOfDay(for: to)) ?? to
                if date < cal.startOfDay(for: from) || date >= end { return false }
            } else if let start = when.start, date < start {
                return false
            }
        }
        let group = Library.group(item)
        if group == Library.mixed {
            return !(excluded.contains(Library.camera) && excluded.contains(Library.downloads))
        }
        return !excluded.contains(group)
    }

    static func load() -> Filter {
        guard let data = UserDefaults.standard.data(forKey: "filter"),
              let filter = try? JSONDecoder().decode(Filter.self, from: data) else { return Filter() }
        return filter
    }

    func save() {
        UserDefaults.standard.set(try? JSONEncoder().encode(self), forKey: "filter")
    }
}
