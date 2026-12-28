fn fromBinding(): Int { let n: Int = await resolved(7) }
fn fromAssignment(): Int { var n: Int = 0; n = await resolved(8) }
fromBinding() + fromAssignment()
