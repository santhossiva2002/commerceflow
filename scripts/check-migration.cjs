const fs = require('node:fs');
const input = fs.readFileSync('src/main/resources/db/migration/V1__create_products.sql', 'utf8');
const bytes = Buffer.from(input.replace(/^\uFEFF/, '').split(/\r?\n/).join(''), 'utf8');
let crc = 0xffffffff;
for (const byte of bytes) {
  crc ^= byte;
  for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
}
const actual = (crc ^ 0xffffffff) | 0;
console.log('Local V1 Flyway CRC32:', actual);
if (process.argv[2] && actual !== Number(process.argv[2])) process.exitCode = 1;
