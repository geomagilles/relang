let pair: *(Timestamp & Timestamp) = timer(1s) and timer(2s);
wait pair
// Error: RL2008
