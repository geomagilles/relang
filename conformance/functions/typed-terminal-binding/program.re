fn fromBinding(): Int { let n: Int = await resolved(7); n }
fn fromAssignment(): Int { var n: Int = 0; n = await resolved(8); n }
fromBinding() + fromAssignment()
