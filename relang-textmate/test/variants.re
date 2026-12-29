sealed type Decision = Approved | Declined type Approved : Decision {} type Declined : Decision { reason: String } let choice: Decision = Approved(); choice
