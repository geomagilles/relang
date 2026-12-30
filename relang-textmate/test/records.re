type Point { x: Int, y: Int = 2, note: String? } let point = Point(1, y: 3); let { x } = point; for { y } in [Point(x)] { y }; point.x
