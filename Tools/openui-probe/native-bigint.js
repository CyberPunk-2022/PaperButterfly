var OpenUIProbe = {
  run(input) {
    const value = BigInt(input) + 2n;
    return JSON.stringify({ type: typeof value, sum: String(value) });
  },
};
