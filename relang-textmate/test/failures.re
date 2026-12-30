fn origin(f: Failure): String = match f { joined: AndFailed -> { let details: FailureMeta = joined.cause.meta; let { sourceId } = details; sourceId }, _ -> f.meta.sourceId }; "😀"
