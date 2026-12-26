import { expect, test } from "vitest";
import { spent } from "../src/react/strings";

test("lo que duró un turno va en segundos sólo si no llega al minuto", () => {
  expect([0, 45, 59, 60, 61, 179, 180, 3725].map(spent)).toEqual(["0 s", "45 s", "59 s", "1 min", "1 min 1 s", "2 min 59 s", "3 min", "62 min 5 s"]);
  expect(spent(59.6)).toBe("1 min");
});
