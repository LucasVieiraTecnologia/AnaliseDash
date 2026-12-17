# Fiat Argo Drive 1.3 8V Firefly Flex · 2018 — revisão 1

## Fabricante e fichas técnicas
- Firefly 1.332 cm³, quatro cilindros, corrente de comando. Tanque 48 L. Partida a frio por aquecimento de combustível nas versões equipadas; o manual descreve ativação em torno de 16 °C com etanol ou mistura. Não aplicar o diagnóstico de tanquinho dos motores Fire. Ignição com bobinas individuais; aplicação de catálogo NGK ILMAR8C9D e U5443, a confirmar pelo motor/chassi. Pressão exata do trilho não confirmada por documento de fabricante.
- Drive 1.3 manual: etanol 9,2/10,2 e gasolina 12,9/14,3 km/L, cidade/estrada, PBE 2018 e ficha técnica. No PBE 2018, o GSR marcou 8,9/10,0 no etanol e 12,7/14,4 na gasolina, cidade/estrada. Há relato de proprietário próximo de 10 E e 13 G em cidade, sem metodologia de medição. Não inventar um limite de defeito com uma única viagem. Comparar vários tanques e trajetos com carga e tráfego equivalentes.

Como triagem do próprio veículo, queda repetida de cerca de 20% em relação a uma linha de base tanque-a-tanque pode motivar inspeção depois de igualar rota e combustível. É um critério de investigação, não limite Fiat. Sem linha de base e condições comparáveis, deixe o consumo inconclusivo.

## Interpretação das leituras
- ECT: acompanhar tendência e estabilidade em carga. Os pontos de 1ª/2ª velocidade da ventoinha, o tempo médio de aquecimento e a faixa Fiat específica da calibração não foram confirmados.
- Sonda B1S1: verificar tipo de sensor e PID. A faixa ~0,1–0,9 V e cruzamento em 0,45 V são de sonda estreita, quando aplicável; a leitura de mistura pode vir de equivalência/corrente em outros PIDs. Não aplicar a faixa nem frequência a sonda de banda larga. Frequência mínima específica não confirmada.
- MAP: 25–50 kPa em lenta quente é triagem geral com altitude/carga e comando variável, não referência Fiat para Firefly. Compare com barômetro no motor desligado e com TPS/rotação sob carga. Trims ±10% como orientação em malha fechada estável; confirmar adaptação, combustível e PIDs efetivamente válidos. TPS/avanço: observar coerência com carga, marcha e fase do comando, sem transferir números de Fire.
- Tensão de repouso nos bornes e carga são medidas distintas. ~12,6 V indica referência geral em repouso; estratégia Start&Stop/gerenciamento de carga pode variar tensão em operação. Bateria EFB/AGM somente conforme etiqueta e versão; não presumir EFB como universal. Partidas e paradas do Start&Stop podem aparecer como RPM zero sem desligamento da ignição.

## Comunicação
- 10GF é hipótese de família da ECU e CAN ISO 15765-4 11-bit/500 kbit/s é esperado, mas confirmar pelo adaptador. 0902/0904 e 0152 dependem da configuração e do que a ECU responde; ausência significa indisponível. Códigos de rede U não condenam módulos. OBD genérico não coleta toda a rede CAN.

## Sintomas e hipóteses para verificar
- Falha de ignição: cruzar DTC, cilindro, carga e mistura para orientar teste de bobina individual/vela/injetor. Start&Stop indisponível: verificar carga/condição da bateria nos bornes e pré-condições da função. DTC de fase/variador: confirmar sincronismo, circuito e condições de lubrificação antes de atribuir à corrente. Marcha lenta/TBI: comparar posição pedida/real e verificar admissão conforme dados disponíveis. Para DTC de rede, confirmar tensão e comunicação; não dirigir teste a outros módulos sem acesso adequado. Hipóteses de oficina, sem incidência confirmada.

Fontes: manual https://servicos.fiat.com.br/content/dam/fiat/products/handbooks/358/2018/handbook-2018-argo.pdf ; ficha https://www.revistaauto.com.br/ficha-tecnica-fiat-argo-drive-1-3-2018/ ; PBE 2018 https://www.gov.br/inmetro/pt-br/assuntos/regulamentacao/avaliacao-da-conformidade/programa-brasileiro-de-etiquetagem/tabelas-de-eficiencia-energetica/veiculos-automotivos-pbe-veicular/veiculos-leves-2018 ; relatos https://www.carroclub.com.br/carros/fiat/argo/2018/opiniao-do-dono/?versao=Fiat+Argo+Drive+1.3+8V ; catálogo ECU https://autocenterpinheiro.com.br/consulta-ecu/catalogo-modulos/marca/4?page=1 .
