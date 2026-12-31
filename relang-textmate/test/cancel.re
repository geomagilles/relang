let icon = "😀"; let alarm = timer(1ms); let tasks = [alarm, alarm]; let stopped = tasks.cancel(); alarm.cancel(); alarm.hasFailed()
