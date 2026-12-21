# Veículo OBD-II multimarcas (referência genérica) — revisão 1

## Escopo e limites
- Este perfil atende veículos compatíveis com OBD-II / SAE J1979 de diferentes marcas (1.0 a 2.0+ Flex ou gasolina) usando protocolos ISO 14230-4 (KWP2000 rápido ou 5-baud), ISO 9141-2, SAE J1850 e CAN ISO 15765-4.
- Não há ficha técnica específica de fabricante, capacidade de tanque, vela, pressão de combustível ou temperatura oficial de disparo de ventoinha neste perfil. Não invente limites específicos da montadora.

## Interpretação das leituras
- ECT (temperatura do líquido de arrefecimento): avalie a curva de aquecimento e a estabilidade. A triagem do app sinaliza 100 °C (atenção) e 105 °C (crítico) como referência genérica, sem substituir os disparos de ventoinha do fabricante.
- Consumo estimado: quando o veículo expõe fluxo de combustível direto (`015E`), ele é priorizado. Quando expõe MAF (`0110`), o cálculo usa massa de ar real medida; na ausência de ambos, estima via densidade/velocidade com MAP, IAT, RPM e cilindrada selecionada. Em qualquer caso, trate o valor como estimativa e compare com abastecimentos tanque a tanque.
- MAP e MAF: em lenta quente sem carga pesada, referência genérica de triagem de MAP é 25–50 kPa (dependente de altitude e motor). Com motor parado e ignição ligada, MAP deve se aproximar da pressão barométrica local.
- Trims de combustível (STFT / LTFT): ±10% com motor aquecido e em malha fechada é referência genérica de triagem. Desvios persistentes orientam inspeção de entrada falsa de ar, combustível, sensores ou pressão de linha. Não conclua percentual real de etanol apenas pelos trims.
- Sonda lambda: a faixa 0,1–0,9 V e o cruzamento em 0,45 V aplicam-se apenas a sondas estreitas (narrowband) em malha fechada. A taxa de amostragem via OBD-II (especialmente K-Line) não equivale a osciloscópio.
- Tensão elétrica: ~12,6 V em repouso e ~13,2–14,8 V com motor ligado são referências genéricas para sistemas convencionais 12 V (sistemas com alternador inteligente podem variar conforme carga). Confirme nos bornes da bateria antes de substituir peças.

## Comunicação
- O protocolo efetivo é informado por `ATDPN` / negociação ELM327. Em carros pré-CAN (KWP2000 ou ISO 9141-2), VIN (`0902`), calibração (`0904`) e parte dos PIDs Mode 01 podem não estar disponíveis; a ausência desses campos não indica defeito.
- Códigos pendentes (`07`) diferem de códigos confirmados (`03`). Sempre separe observação, hipótese e teste de verificação.

Fontes: SAE J1979 / ISO 15031-5 https://archive.org/details/gov.law.sae.j1979.2002 ; ISO 14230-4 (KWP2000) e ISO 15765-4 (CAN OBD-II).
