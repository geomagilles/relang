type Decision = Approved | Declined type Approved {} type Declined { reason: String } let choice: Decision = Approved(); choice
